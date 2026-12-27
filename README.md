# ProfileTrace

See which Spring Boot configuration value wins, where it came from, and what it overrides. Compare two profiles or config directories before starting the application.

[简体中文](README.zh-CN.md) · [Apache-2.0](LICENSE)

```console
$ java -jar target/profiletrace.jar why --dir examples/demo --profiles prod --show-values billing.dry-run
billing.dry-run [prod,observability]
  effective   "false"  application-prod.yml:2
  winner      "false"  application-prod.yml:2
  overridden  "true"  application.yml:9
```

ProfileTrace uses [Spring Boot's Config Data loader](https://docs.spring.io/spring-boot/reference/features/external-config.html) to apply the profile order, imports, and file precedence. It runs from a single JAR and does not start your application.

## Install

Download [`profiletrace.jar`](https://github.com/Hhaizhr/profiletrace/releases/latest/download/profiletrace.jar) and run `java -jar profiletrace.jar --help` with Java 17 or newer.

## Try the demo from source

Build with JDK 17 or newer. The Maven Wrapper downloads Maven on the first build.

```sh
./mvnw -B -ntp verify
java -jar target/profiletrace.jar diff --dir examples/demo --from staging --to prod --show-values
```

On Windows, use `mvnw.cmd -B -ntp verify`. To run an already-built JAR, you only need Java 17 or newer.

In the demo, `billing.endpoint` changes even though its definition stays on the same line. The two profiles supply different values for the `billing.host` placeholder.

```text
changed billing.endpoint
  - "https://staging.example.test/v1"  application.yml:10
  + "https://api.example.test/v1"  application.yml:10
```

## Use it on your project

`--dir` defaults to `src/main/resources`. Omit the profile selection to use the active or default profiles declared in the configuration. For multiple profiles, pass them in order, for example `--profiles prod,region-eu`.

```sh
# Explain one value under the production profile
java -jar target/profiletrace.jar why --profiles prod server.port

# Keep a build from passing if an important config value changes
java -jar target/profiletrace.jar diff --from staging --to prod \
  --key billing.dry-run --fail-on-change --json

# Compare two revisions under the same profile
java -jar target/profiletrace.jar diff \
  --dir ../baseline/src/main/resources --to-dir src/main/resources \
  --from prod --to prod --fail-on-change
```

Values are hidden in text and JSON by default, including overrides and unresolved expressions. Origins, keys, and the presence of a change are still reported. Pass `--show-values` to display values. Use it with sample data or in a private terminal.

| Exit | Meaning |
| --- | --- |
| `0` | Command completed. Plain `diff` returns 0 even when it finds differences. |
| `1` | `why` could not find the key, or `diff --fail-on-change` found a difference. |
| `2` | Invalid command, config load error, or a requested diff key was absent from both sides. |

## Scope

- The JAR uses Spring Boot 4.2.1. It reads `application.yml`, `application.yaml`, and `application.properties`, including profile-specific files, multi-document files, profile groups, and local imports. `classpath:` starts at the selected config directory. Under Spring's file-import rules, explicit relative `file:` imports use the working directory.
- Reports use the exact flattened keys from the files, including indices such as `app.hosts[0]`. The diff compares scalar values as text and skips the `spring.config.*` and `spring.profiles.*` directives by default. A repeated `--key` option can select specific keys, including directives.
- The snapshot covers file-backed property sources. Runtime environment variables, JVM properties, custom or remote configuration providers, and values produced by bean binding or application code are outside that snapshot. A missing or circular placeholder is labelled `unresolved`. The value comparison uses its raw expression in that case.
- File and line indicate where a property is defined. When it contains a placeholder, use `why` on the referenced key to locate the definition of that input.

Run `java -jar target/profiletrace.jar --help` or append `--help` to either command for all options. Reproducible examples with a small config directory make good bug reports, especially when you can include the expected winning definition.

## License

[Apache License 2.0](LICENSE).
