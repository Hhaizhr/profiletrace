package io.profiletrace;

import java.io.PrintWriter;
import java.util.List;

import io.profiletrace.ConfigSnapshot.Definition;
import io.profiletrace.ConfigSnapshot.EffectiveValue;
import io.profiletrace.ProfileTrace.Change;
import tools.jackson.databind.json.JsonMapper;

final class Reports {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final PrintWriter out;
    private final boolean showValues;
    private final boolean json;

    Reports(PrintWriter out, boolean showValues, boolean json) {
        this.out = out;
        this.showValues = showValues;
        this.json = json;
    }

    void why(String key, ConfigSnapshot snapshot, List<Definition> definitions) {
        Value winner = definitions.isEmpty() ? null : visible(snapshot.effective(definitions.get(0)));
        var sources = definitions.stream()
                .map(source -> new Source(source.origin(), this.showValues ? source.value() : null))
                .toList();
        if (this.json) {
            printJson(new Explanation(key, snapshot.profiles(), winner, sources));
            return;
        }

        this.out.println(safeText(key) + " [" + profileLabel(snapshot.profiles()) + "]");
        if (winner == null) {
            this.out.println("  No definition found.");
            return;
        }
        this.out.println("  effective   " + display(winner) + "  " + safeText(winner.origin()));
        for (int index = 0; index < sources.size(); index++) {
            Source source = sources.get(index);
            this.out.printf("  %-11s %s  %s%n", index == 0 ? "winner" : "overridden",
                    display(source.rawValue()), safeText(source.origin()));
        }
    }

    void diff(List<String> fromProfiles, List<String> toProfiles, List<Change> changes) {
        List<Difference> differences = changes.stream()
                .map(change -> new Difference(change.key(), change.kind().label(),
                        visible(change.before()), visible(change.after())))
                .toList();
        if (this.json) {
            printJson(new Comparison(fromProfiles, toProfiles, differences));
            return;
        }

        this.out.printf("[%s] -> [%s]%n", profileLabel(fromProfiles), profileLabel(toProfiles));
        if (differences.isEmpty()) {
            this.out.println("No value differences.");
            return;
        }
        for (Difference change : differences) {
            this.out.println(change.kind() + " " + safeText(change.key()));
            if (change.before() != null) {
                this.out.println("  - " + display(change.before()) + "  " + safeText(change.before().origin()));
            }
            if (change.after() != null) {
                this.out.println("  + " + display(change.after()) + "  " + safeText(change.after().origin()));
            }
        }
    }

    private Value visible(EffectiveValue value) {
        if (value == null) {
            return null;
        }
        return new Value(value.origin(), value.unresolved(), this.showValues ? value.value() : null);
    }

    private String display(Value value) {
        return display(value.value()) + (value.unresolved() ? " (unresolved)" : "");
    }

    private String display(String value) {
        return value == null ? "[hidden]" : JSON.writeValueAsString(value);
    }

    private static String profileLabel(List<String> profiles) {
        return safeText(String.join(",", profiles));
    }

    static String safeText(String value) {
        return value.replaceAll("\\p{Cntrl}", "?");
    }

    private void printJson(Object report) {
        this.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
    }

    private record Source(String origin, String rawValue) {
    }

    private record Value(String origin, boolean unresolved, String value) {
    }

    private record Explanation(String key, List<String> profiles, Value effective, List<Source> definitions) {
    }

    private record Difference(String key, String kind, Value before, Value after) {
    }

    private record Comparison(List<String> fromProfiles, List<String> toProfiles, List<Difference> changes) {
    }
}
