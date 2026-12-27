package io.profiletrace;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;

import io.profiletrace.ConfigSnapshot.EffectiveValue;
import io.profiletrace.ConfigSnapshot.InputException;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

@Command(name = "profiletrace", version = "ProfileTrace 0.1.0", mixinStandardHelpOptions = true,
        description = "Explain and compare Spring Boot file configuration before startup.",
        subcommands = {ProfileTrace.Why.class, ProfileTrace.Diff.class})
public final class ProfileTrace implements Runnable {

    @Spec
    private CommandSpec cli;

    public static void main(String[] arguments) {
        System.exit(commandLine().execute(arguments));
    }

    static CommandLine commandLine() {
        return new CommandLine(new ProfileTrace())
                .setExecutionExceptionHandler((failure, command, parsed) -> {
                    if (failure instanceof InputException input) {
                        command.getErr().println("Error: " + Reports.safeText(input.getMessage()));
                    }
                    else {
                        command.getErr().println("Error: " + failure.getClass().getSimpleName());
                    }
                    return 2;
                });
    }

    @Override
    public void run() {
        this.cli.commandLine().usage(this.cli.commandLine().getOut());
    }

    static final class OutputOptions {

        @Option(names = "--show-values", description = "Reveal configuration values in output.")
        private boolean showValues;

        @Option(names = "--json", description = "Emit structured JSON.")
        private boolean json;

        Reports writer(PrintWriter out) {
            return new Reports(out, this.showValues, this.json);
        }
    }

    @Command(name = "why", mixinStandardHelpOptions = true,
            description = "Show the winning definition and every overridden source for a key.")
    static final class Why implements Callable<Integer> {

        @Spec
        private CommandSpec cli;

        @Mixin
        private OutputOptions output;

        @Option(names = "--dir", defaultValue = "src/main/resources", paramLabel = "DIR",
                description = "Config directory (default: ${DEFAULT-VALUE}).")
        private Path directory;

        @Option(names = "--profiles", paramLabel = "LIST", description = "Comma-separated active profiles.")
        private String profiles;

        @Parameters(index = "0", paramLabel = "KEY", description = "Exact, flattened configuration key.")
        private String key;

        @Override
        public Integer call() {
            ConfigSnapshot snapshot = ConfigSnapshot.load(this.directory, this.profiles);
            var definitions = snapshot.definitions(this.key);
            var report = this.output.writer(this.cli.commandLine().getOut());
            report.why(this.key, snapshot, definitions);
            return definitions.isEmpty() ? 1 : 0;
        }
    }

    @Command(name = "diff", mixinStandardHelpOptions = true,
            description = "Compare resolved values between two profile selections or config directories.")
    static final class Diff implements Callable<Integer> {

        @Spec
        private CommandSpec cli;

        @Mixin
        private OutputOptions output;

        @Option(names = "--dir", defaultValue = "src/main/resources", paramLabel = "DIR",
                description = "Left config directory and default right directory (default: ${DEFAULT-VALUE}).")
        private Path directory;

        @Option(names = "--to-dir", paramLabel = "DIR", description = "Right config directory.")
        private Path toDirectory;

        @Option(names = "--from", paramLabel = "LIST", description = "Left active profiles, comma-separated.")
        private String from;

        @Option(names = "--to", paramLabel = "LIST", description = "Right active profiles, comma-separated.")
        private String to;

        @Option(names = "--key", paramLabel = "KEY", description = "Compare this exact key. May be repeated.")
        private List<String> keys = List.of();

        @Option(names = "--fail-on-change", description = "Return exit code 1 when a difference is found.")
        private boolean failOnChange;

        @Override
        public Integer call() {
            ConfigSnapshot left = ConfigSnapshot.load(this.directory, this.from);
            Path rightDirectory = this.toDirectory == null ? this.directory : this.toDirectory;
            ConfigSnapshot right = ConfigSnapshot.load(rightDirectory, this.to);
            var candidates = left.keys();
            candidates.addAll(right.keys());
            if (this.keys.isEmpty()) {
                candidates.removeIf(key -> key.startsWith("spring.config.") || key.startsWith("spring.profiles."));
            }
            else {
                for (String key : this.keys) {
                    if (!candidates.contains(key)) {
                        throw new InputException("Key is absent from both selections: " + key);
                    }
                }
                candidates.retainAll(this.keys);
            }

            List<Change> changes = new ArrayList<>();
            for (String key : candidates) {
                EffectiveValue before = effective(left, key);
                EffectiveValue after = effective(right, key);
                if (before != null && after != null && before.sameValue(after)) {
                    continue;
                }
                Kind kind = before == null ? Kind.ADDED : after == null ? Kind.REMOVED : Kind.CHANGED;
                changes.add(new Change(key, kind, before, after));
            }
            this.output.writer(this.cli.commandLine().getOut()).diff(left.profiles(), right.profiles(), changes);
            return this.failOnChange && !changes.isEmpty() ? 1 : 0;
        }

        private EffectiveValue effective(ConfigSnapshot snapshot, String key) {
            var definitions = snapshot.definitions(key);
            return definitions.isEmpty() ? null : snapshot.effective(definitions.get(0));
        }
    }

    enum Kind {
        ADDED, REMOVED, CHANGED;

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    record Change(String key, Kind kind, EffectiveValue before, EffectiveValue after) {
    }
}
