package dev.nixoly.nixlib.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Requirements {

    private static final Requirements NONE = new Requirements(List.of(), 0, List.of(), List.of());

    private final List<Check> checks;
    private final int minimum;
    private final List<ActionLine> denyActions;
    private final List<ActionLine> successActions;

    private Requirements(List<Check> checks, int minimum, List<ActionLine> denyActions, List<ActionLine> successActions) {
        this.checks = checks;
        this.minimum = minimum;
        this.denyActions = denyActions;
        this.successActions = successActions;
    }

    public static Requirements none() {
        return NONE;
    }

    public static Requirements parse(Object raw, RequirementRegistry registry) {
        if (raw == null) {
            return NONE;
        }
        if (raw instanceof List<?> lines) {
            return new Requirements(parseLines(lines, registry), Integer.MAX_VALUE, List.of(), List.of());
        }
        if (!(raw instanceof Map<?, ?> section)) {
            throw new IllegalArgumentException("requirements must be a list or a section, got " + raw);
        }
        section.forEach((key, value) -> {
            if (value instanceof Map<?, ?> stray && stray.get("type") != null) {
                throw new IllegalArgumentException("requirement '" + key + "' must be below 'requirements'");
            }
        });
        Object nested = section.get("requirements");
        List<Check> checks;
        if (nested instanceof Map<?, ?> named) {
            checks = new ArrayList<>(named.size());
            for (Map.Entry<?, ?> entry : named.entrySet()) {
                if (!(entry.getValue() instanceof Map<?, ?> spec)) {
                    throw new IllegalArgumentException("requirement '" + entry.getKey() + "' must be a section");
                }
                checks.add(fromSection(String.valueOf(entry.getKey()), spec, registry));
            }
        } else if (nested instanceof List<?> lines) {
            checks = parseLines(lines, registry);
        } else {
            checks = List.of();
        }
        Object min = section.get("minimum-requirements");
        int minimum = min == null ? Integer.MAX_VALUE : Integer.parseInt(String.valueOf(min).trim());
        return new Requirements(List.copyOf(checks), minimum, ActionLine.parseAll(strings(section.get("deny-actions"))),
                ActionLine.parseAll(strings(section.get("success-actions"))));
    }

    public boolean isEmpty() {
        return checks.isEmpty();
    }

    public boolean test(ActionContext context) {
        if (checks.isEmpty()) {
            return true;
        }
        int needed = Math.min(minimum, checks.size());
        int passed = 0;
        int left = checks.size();
        for (Check check : checks) {
            left--;
            if (check.requirement.test(context)) {
                passed++;
                if (passed >= needed) {
                    return true;
                }
            } else if (passed + left < needed) {
                return false;
            }
        }
        return passed >= needed;
    }

    public boolean apply(ActionContext context, ActionRegistry actions) {
        if (checks.isEmpty()) {
            return true;
        }
        int needed = Math.min(minimum, checks.size());
        List<Check> passing = new ArrayList<>(checks.size());
        List<Check> failing = new ArrayList<>(2);
        for (Check check : checks) {
            (check.requirement.test(context) ? passing : failing).add(check);
        }
        if (passing.size() < needed) {
            if (actions != null) {
                for (Check check : failing) {
                    if (!check.deny.isEmpty() && !context.halted()) {
                        actions.runParsed(check.deny, context);
                    }
                }
                if (!context.halted()) {
                    actions.runParsed(denyActions, context);
                }
            }
            return false;
        }
        for (Check check : passing) {
            check.requirement.take(context);
        }
        if (actions != null) {
            actions.runParsed(successActions, context);
        }
        return true;
    }

    private static List<Check> parseLines(List<?> lines, RequirementRegistry registry) {
        List<Check> out = new ArrayList<>(lines.size());
        for (Object line : lines) {
            String text = String.valueOf(line).trim();
            boolean negate = text.startsWith("!");
            if (negate) {
                text = text.substring(1).trim();
            }
            if (!text.startsWith("[") || text.indexOf(']') < 0) {
                throw new IllegalArgumentException("requirement line must look like '[type] value', got '" + line + "'");
            }
            int end = text.indexOf(']');
            String type = text.substring(1, end).trim().toLowerCase(Locale.ROOT);
            String value = text.substring(end + 1).trim();
            Requirement requirement = registry.create(new RequirementSpec(type, value, null));
            out.add(new Check(negate ? requirement.negate() : requirement, List.of()));
        }
        return List.copyOf(out);
    }

    private static Check fromSection(String name, Map<?, ?> spec, RequirementRegistry registry) {
        Object rawType = spec.get("type");
        if (rawType == null) {
            throw new IllegalArgumentException("requirement '" + name + "' has no type");
        }
        String type = String.valueOf(rawType).trim().toLowerCase(Locale.ROOT);
        boolean negate = type.startsWith("!");
        if (negate) {
            type = type.substring(1).trim();
        }
        Object value = spec.get("value");
        Requirement requirement = registry.create(new RequirementSpec(type, value == null ? null : String.valueOf(value), spec));
        return new Check(negate ? requirement.negate() : requirement, ActionLine.parseAll(strings(spec.get("deny-actions"))));
    }

    private record Check(Requirement requirement, List<ActionLine> deny) {
    }

    private static List<String> strings(Object raw) {
        if (raw instanceof List<?> list) {
            List<String> out = new ArrayList<>(list.size());
            for (Object item : list) {
                out.add(String.valueOf(item));
            }
            return List.copyOf(out);
        }
        if (raw != null) {
            return List.of(String.valueOf(raw));
        }
        return List.of();
    }
}
