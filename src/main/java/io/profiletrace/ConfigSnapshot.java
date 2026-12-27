package io.profiletrace;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeSet;

import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.config.ConfigDataNotFoundException;
import org.springframework.boot.context.config.InvalidConfigDataPropertyException;
import org.springframework.boot.origin.Origin;
import org.springframework.boot.origin.OriginLookup;
import org.springframework.boot.origin.TextResourceOrigin;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.util.ResourceUtils;

final class ConfigSnapshot {

    private static final String INPUTS = "profiletraceInputs";

    private final Path directory;
    private final StandardEnvironment environment;

    private ConfigSnapshot(Path directory, StandardEnvironment environment) {
        this.directory = directory;
        this.environment = environment;
    }

    static ConfigSnapshot load(Path inputDirectory, String profiles) {
        Path directory = inputDirectory.toAbsolutePath().normalize();
        if (!Files.isDirectory(directory)) {
            throw new InputException("Config directory does not exist or is not a directory: " + inputDirectory);
        }

        var environment = new StandardEnvironment();
        var sources = environment.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);

        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("spring.config.location", "classpath:/");
        if (profiles != null) {
            inputs.put("spring.profiles.active", normalizeProfiles(profiles));
        }
        sources.addFirst(new MapPropertySource(INPUTS, inputs));

        try {
            ConfigDataEnvironmentPostProcessor.applyTo(environment, new LocalResources(directory), null);
        }
        catch (RuntimeException failure) {
            throw explainLoadFailure(directory, failure);
        }
        sources.remove(INPUTS);
        return new ConfigSnapshot(directory, environment);
    }

    private static String normalizeProfiles(String profiles) {
        List<String> names = Arrays.stream(profiles.split(",", -1)).map(String::strip).toList();
        if (names.stream().anyMatch(String::isEmpty)) {
            throw new InputException("Use a comma-separated list of non-empty profile names.");
        }
        return String.join(",", names);
    }

    private static InputException explainLoadFailure(Path directory, RuntimeException failure) {
        Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof InputException input) {
                return input;
            }
            if (cause instanceof InvalidConfigDataPropertyException invalid) {
                String location = describeOrigin(directory, invalid.getProperty().getOrigin(), "unknown source");
                return new InputException("Invalid Spring Boot configuration directive at " + location + ".");
            }
            if (cause instanceof ConfigDataNotFoundException) {
                return new InputException("A required config import could not be found. Check spring.config.import.");
            }
            cause = cause.getCause();
        }
        return new InputException("Could not load Spring Boot configuration ("
                + failure.getClass().getSimpleName() + "). Check the file syntax, profiles, and imports.");
    }

    List<String> profiles() {
        String[] active = this.environment.getActiveProfiles();
        return List.of(active.length == 0 ? this.environment.getDefaultProfiles() : active);
    }

    NavigableSet<String> keys() {
        var keys = new TreeSet<String>();
        for (var source : this.environment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                keys.addAll(Arrays.asList(enumerable.getPropertyNames()));
            }
        }
        return keys;
    }

    List<Definition> definitions(String key) {
        List<Definition> definitions = new ArrayList<>();
        for (var source : this.environment.getPropertySources()) {
            Object value = source.getProperty(key);
            if (value != null) {
                Origin origin = OriginLookup.getOrigin(source, key);
                definitions.add(new Definition(String.valueOf(value),
                        describeOrigin(this.directory, origin, source.getName())));
            }
        }
        return definitions;
    }

    EffectiveValue effective(Definition winner) {
        try {
            return new EffectiveValue(this.environment.resolveRequiredPlaceholders(winner.value()),
                    false, winner.origin());
        }
        catch (IllegalArgumentException failure) {
            return new EffectiveValue(winner.value(), true, winner.origin());
        }
    }

    private static String describeOrigin(Path directory, Origin origin, String sourceName) {
        if (origin instanceof TextResourceOrigin text && text.getResource() != null) {
            try {
                Path file = text.getResource().getFile().toPath().toAbsolutePath().normalize();
                String path = (file.startsWith(directory) ? directory.relativize(file) : file)
                        .toString().replace(file.getFileSystem().getSeparator(), "/");
                return path + (text.getLocation() == null ? "" : ":" + (text.getLocation().getLine() + 1));
            }
            catch (IOException ignored) {
                return text.toString();
            }
        }
        return origin == null ? sourceName : origin.toString();
    }

    record Definition(String value, String origin) {
    }

    record EffectiveValue(String value, boolean unresolved, String origin) {

        boolean sameValue(EffectiveValue other) {
            return this.unresolved == other.unresolved && this.value.equals(other.value);
        }
    }

    static final class InputException extends RuntimeException {

        InputException(String message) {
            super(message);
        }
    }

    private static final class LocalResources extends DefaultResourceLoader {

        private final Path root;

        LocalResources(Path root) {
            this.root = root;
        }

        @Override
        public Resource getResource(String location) {
            if (location.startsWith(CLASSPATH_URL_PREFIX)) {
                String relative = location.substring(CLASSPATH_URL_PREFIX.length()).replaceFirst("^/+", "");
                Path path = this.root.resolve(relative).normalize();
                if (!path.startsWith(this.root)) {
                    throw new InputException("A classpath import points outside the config directory.");
                }
                return new FileSystemResource(path);
            }
            try {
                var url = ResourceUtils.toURL(location);
                if ("file".equals(url.getProtocol()) && url.getHost().isEmpty()) {
                    return super.getResource(location);
                }
            }
            catch (MalformedURLException ignored) {
                // Other import types have no resource mapping in this CLI.
            }
            throw new InputException("Unsupported config import. Use a local file or classpath location.");
        }
    }
}
