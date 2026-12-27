package io.profiletrace;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ProfileTraceTest {

    @TempDir
    private Path config;

    @Test
    void tracesImportsAndProfileDocumentsInPrecedenceOrder() throws IOException {
        file("application.yml", """
                spring:
                  config:
                    import: classpath:config/shared.properties
                  profiles:
                    group:
                      prod: [metrics]
                app:
                  mode: base
                ---
                spring:
                  config:
                    activate:
                      on-profile: "prod & metrics"
                app:
                  mode: activated
                """);
        file("config/shared.properties", "app.mode=imported\n");
        file("application-prod.yml", "app:\n  mode: prod-yaml\n");
        file("application-prod.properties", "app.mode=prod-properties\n");
        file("application-metrics.properties", "app.mode=metrics\n");

        Result result = run("why", "--profiles", "prod", "--show-values", "--json", "app.mode");
        assertEquals(0, result.exit(), result.err());
        JsonNode report = result.json();
        assertEquals("metrics", report.path("effective").path("value").asString());
        var definitions = report.path("definitions");
        assertEquals(6, definitions.size());
        assertEquals("application-metrics.properties:1", definitions.get(0).path("origin").asString());
        assertEquals("application-prod.properties:1", definitions.get(1).path("origin").asString());
        assertEquals("application-prod.yml:2", definitions.get(2).path("origin").asString());
        assertEquals("activated", definitions.get(3).path("rawValue").asString());
        assertEquals("config/shared.properties:1", definitions.get(4).path("origin").asString());
        assertEquals("base", definitions.get(5).path("rawValue").asString());
    }

    @Test
    void resolvesPlaceholdersAcrossSourcesAndHonorsProfileOrder() throws IOException {
        file("application.properties", """
                app.url=https://${app.host}/api
                app.timeout=${PROFILETRACE_UNSET:25}
                """);
        file("application-a.properties", "app.host=one.example.test\n");
        file("application-b.properties", "app.host=two.example.test\n");

        Result result = run("diff", "--from", "a,b", "--to", "b,a",
                "--key", "app.url", "--key", "app.timeout", "--show-values", "--json", "--fail-on-change");
        assertEquals(1, result.exit(), result.err());
        JsonNode changes = result.json().path("changes");
        assertEquals(1, changes.size());
        assertEquals("app.url", changes.get(0).path("key").asString());
        assertEquals("https://two.example.test/api", changes.get(0).path("before").path("value").asString());
        assertEquals("https://one.example.test/api", changes.get(0).path("after").path("value").asString());
    }

    @Test
    void keepsUnresolvedExpressionsAndMasksAllValuesByDefault() throws IOException {
        file("application.properties", """
                app.literal=example-private-value
                app.cycle=${app.other}
                app.other=${app.cycle}
                """);
        file("application-prod.properties", """
                app.literal=other-example-private-value
                app.external=${PATH}
                """);

        Result external = run("why", "--profiles", "prod", "--json", "app.external");
        assertEquals(0, external.exit(), external.err());
        assertTrue(external.json().path("effective").path("unresolved").asBoolean());
        assertTrue(external.json().path("effective").path("value").isNull());
        assertTrue(external.json().path("definitions").get(0).path("rawValue").isNull());
        assertFalse(external.out().contains("${PATH}"));

        Result cycle = run("why", "--json", "app.cycle");
        assertTrue(cycle.json().path("effective").path("unresolved").asBoolean());

        Result diff = run("diff", "--to", "prod", "--json");
        assertEquals(0, diff.exit(), diff.err());
        assertFalse(diff.out().contains("example-private-value"));
        assertEquals(2, diff.json().path("changes").size());
    }

    @Test
    void comparesSeparateDirectoriesAndReportsAddedAndRemovedKeys() throws IOException {
        file("application.properties", "app.old=true\napp.same=1\n");
        file("next dir/application.yaml", "app:\n  new: true\n  same: 1\n");

        var result = run("diff", "--to-dir", this.config.resolve("next dir").toString(),
                "--fail-on-change", "--json");
        assertEquals(1, result.exit(), result.err());
        JsonNode changes = result.json().path("changes");
        assertEquals(2, changes.size());
        assertEquals("added", changes.get(0).path("kind").asString());
        assertTrue(changes.get(0).path("before").isNull());
        assertEquals("removed", changes.get(1).path("kind").asString());
        assertTrue(changes.get(1).path("after").isNull());
    }

    @Test
    void usesConfiguredDefaultsAndKeepsListIndices() throws IOException {
        file("application.yml", """
                spring:
                  profiles:
                    default: local
                """);
        file("application-local.yml", "app:\n  hosts: [localhost, example.test]\n");

        Result result = run("why", "--json", "--show-values", "app.hosts[1]");
        assertEquals(0, result.exit(), result.err());
        assertEquals("local", result.json().path("profiles").get(0).asString());
        assertEquals("example.test", result.json().path("effective").path("value").asString());
    }

    @Test
    void handlesMissingKeysAndDistinguishesErrorsFromDifferences() throws IOException {
        file("application.properties", "app.mode=normal\n");
        assertEquals(1, run("why", "app.missing").exit());
        assertEquals(0, run("diff", "--fail-on-change").exit());
        assertEquals(2, run("diff", "--key", "app.missing", "--fail-on-change").exit());
        assertEquals(2, run("why", "--profiles", "dev,", "app.mode").exit());
    }

    @Test
    void usesLocalFilesAndRejectsRemoteImports() throws IOException {
        Path imported = file("files with spaces/override.properties", "app.source=local\n");
        file("application.properties", "spring.config.import=" + imported.toUri().toASCIIString() + "\n");
        Result local = run("why", "--show-values", "app.source");
        assertEquals(0, local.exit(), local.err());
        assertTrue(local.out().contains("files with spaces/override.properties:1"));

        file("application.properties", "spring.config.import=http://127.0.0.1:9/remote.properties\n");
        Result remote = run("why", "app.source");
        assertEquals(2, remote.exit());
        assertTrue(remote.err().contains("Unsupported config import"), remote.err());
    }

    @Test
    void hidesConfigContentsInLoadErrors() throws IOException {
        file("application.yml", "app: [example-private-value\n");
        Result result = run("diff", "--to", "prod", "--json");
        assertEquals(2, result.exit());
        assertTrue(result.out().isEmpty());
        assertFalse(result.err().contains("example-private-value"));
    }

    private Path file(String name, String contents) throws IOException {
        Path file = this.config.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, contents);
    }

    private Result run(String command, String... arguments) {
        var options = new ArrayList<>(List.of(command, "--dir", this.config.toString()));
        options.addAll(Arrays.asList(arguments));
        var out = new StringWriter();
        var err = new StringWriter();
        int exit = ProfileTrace.commandLine()
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(options.toArray(String[]::new));
        return new Result(exit, out.toString(), err.toString());
    }

    private record Result(int exit, String out, String err) {

        JsonNode json() {
            return JsonMapper.shared().readTree(out);
        }
    }
}
