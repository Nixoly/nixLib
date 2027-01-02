package dev.nixoly.nixlib.menu;

import dev.nixoly.nixlib.items.ItemMatcher;
import dev.nixoly.nixlib.math.Expression;
import dev.nixoly.nixlib.utils.Warnings;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;

public final class RequirementRegistry {

    private static final Pattern COMPARISON = Pattern.compile("(.+?)\\s+(==|!=|~=|>=|<=|>|<|contains|startswith|endswith|matches)\\s+(.*)",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> OPERATORS = Set.of("==", "!=", "~=", ">=", "<=", ">", "<", "contains", "startswith", "endswith", "matches");

    private final Map<String, Function<RequirementSpec, Requirement>> types = new ConcurrentHashMap<>();

    public RequirementRegistry register(String type, Function<RequirementSpec, Requirement> factory) {
        types.put(type.trim().toLowerCase(Locale.ROOT), factory);
        return this;
    }

    public boolean has(String type) {
        return types.containsKey(type.trim().toLowerCase(Locale.ROOT));
    }

    public Requirement create(RequirementSpec spec) {
        Function<RequirementSpec, Requirement> factory = types.get(spec.type());
        if (factory == null) {
            throw new IllegalArgumentException("unknown requirement type '" + spec.type() + "'");
        }
        return factory.apply(spec);
    }

    public static RequirementRegistry createDefault() {
        RequirementRegistry registry = new RequirementRegistry();
        registry.register("permission", spec -> {
            String node = spec.require("permission", "value");
            return ctx -> ctx.player().hasPermission(ctx.apply(node).trim());
        });
        registry.register("money", RequirementRegistry::money);
        registry.register("item", RequirementRegistry::item);
        registry.register("itemmatch", RequirementRegistry::item);
        registry.register("exp", spec -> experience(spec, false));
        registry.register("level", spec -> experience(spec, true));
        registry.register("expression", RequirementRegistry::expression);
        registry.register("placeholder", RequirementRegistry::comparison);
        registry.register("compare", RequirementRegistry::comparison);
        return registry;
    }

    static double number(ActionContext ctx, String raw) {
        return number(ctx.apply(raw).trim());
    }

    private static double number(String value) {
        String text = value.replace(",", "").replace("_", "");
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static Requirement money(RequirementSpec spec) {
        String amount = spec.require("amount", "value");
        boolean take = spec.flag("take", false);
        return new Requirement() {
            public boolean test(ActionContext ctx) {
                double needed = number(ctx, amount);
                return needed >= 0 && Boolean.TRUE.equals(Integrations.hasMoney(ctx.player(), needed));
            }

            public void take(ActionContext ctx) {
                double needed = number(ctx, amount);
                if (take && needed > 0) {
                    Integrations.money(ctx.player(), needed, false);
                }
            }
        };
    }

    private static Requirement item(RequirementSpec spec) {
        ItemMatcher.Builder builder = ItemMatcher.builder();
        if (spec.section().isEmpty()) {
            String[] parts = spec.require("value").trim().split("\\s+");
            builder.materialPattern(parts[0]);
            int count = parts.length > 1 ? Integer.parseInt(parts[1]) : 1;
            return itemRequirement(builder.build(), String.valueOf(count), false);
        }
        builder.config(spec.section());
        return itemRequirement(builder.build(), spec.string("amount") == null ? "1" : spec.string("amount"), spec.flag("take", false));
    }

    private static Requirement itemRequirement(ItemMatcher matcher, String amount, boolean take) {
        return new Requirement() {
            public boolean test(ActionContext ctx) {
                double needed = number(ctx, amount);
                return needed >= 0 && matcher.has(ctx.player().getInventory(), (int) Math.ceil(needed));
            }

            public void take(ActionContext ctx) {
                if (take) {
                    matcher.take(ctx.player().getInventory(), (int) Math.ceil(number(ctx, amount)));
                }
            }
        };
    }

    private static Requirement experience(RequirementSpec spec, boolean levels) {
        String amount = spec.require("amount", "value");
        boolean take = spec.flag("take", false);
        return new Requirement() {
            public boolean test(ActionContext ctx) {
                double needed = number(ctx, amount);
                Player player = ctx.player();
                return levels ? player.getLevel() >= needed : totalExperience(player) >= needed;
            }

            public void take(ActionContext ctx) {
                int needed = (int) Math.ceil(number(ctx, amount));
                if (!take || needed <= 0) {
                    return;
                }
                if (levels) {
                    ctx.player().giveExpLevels(-needed);
                } else {
                    ctx.player().giveExp(-needed);
                }
            }
        };
    }

    private static Requirement expression(RequirementSpec spec) {
        Expression expression = Expression.compile(spec.require("expression", "value"));
        return ctx -> expression.test(name -> {
            if (name.startsWith("%")) {
                return number(ctx, name);
            }
            Warnings.once("expression-var:" + name, "Requirement expression uses unknown variable '" + name
                    + "'; wrap placeholders in %...%.");
            return Double.NaN;
        });
    }

    private static Requirement comparison(RequirementSpec spec) {
        String left;
        String operator;
        String right;
        String input = spec.string("input");
        if (input != null && !spec.section().isEmpty()) {
            left = input;
            operator = spec.string("operator") == null ? "==" : spec.string("operator");
            right = spec.require("output", "value");
        } else {
            var matcher = COMPARISON.matcher(spec.require("value").trim());
            if (!matcher.matches()) {
                throw new IllegalArgumentException("comparison needs '<left> <operator> <right>', got '" + spec.value() + "'");
            }
            left = matcher.group(1);
            operator = matcher.group(2);
            right = matcher.group(3);
        }
        String op = operator.trim().toLowerCase(Locale.ROOT);
        if (!OPERATORS.contains(op)) {
            throw new IllegalArgumentException("unknown operator " + operator);
        }
        Pattern regex = op.equals("matches") ? Pattern.compile(right) : null;
        return ctx -> {
            String a = ctx.apply(left).trim();
            String b = ctx.apply(right).trim();
            switch (op) {
                case "==":
                    return numeric(a, b) ? number(a) == number(b) : a.equals(b);
                case "!=":
                    return numeric(a, b) ? number(a) != number(b) : !a.equals(b);
                case "~=":
                    return a.equalsIgnoreCase(b);
                case "contains":
                    return a.toLowerCase(Locale.ROOT).contains(b.toLowerCase(Locale.ROOT));
                case "startswith":
                    return a.toLowerCase(Locale.ROOT).startsWith(b.toLowerCase(Locale.ROOT));
                case "endswith":
                    return a.toLowerCase(Locale.ROOT).endsWith(b.toLowerCase(Locale.ROOT));
                case "matches":
                    return regex.matcher(a).matches();
                default:
                    double x = number(a);
                    double y = number(b);
                    return switch (op) {
                        case ">" -> x > y;
                        case "<" -> x < y;
                        case ">=" -> x >= y;
                        default -> x <= y;
                    };
            }
        };
    }

    private static boolean numeric(String a, String b) {
        return looksNumeric(a) && looksNumeric(b) && !Double.isNaN(number(a)) && !Double.isNaN(number(b));
    }

    private static boolean looksNumeric(String text) {
        if (text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!(Character.isDigit(c) || c == '.' || c == ',' || c == '_' || (i == 0 && c == '-'))) {
                return false;
            }
        }
        return true;
    }

    static int totalExperience(Player player) {
        int level = player.getLevel();
        int base;
        if (level <= 16) {
            base = level * level + 6 * level;
        } else if (level <= 31) {
            base = (int) (2.5 * level * level - 40.5 * level + 360);
        } else {
            base = (int) (4.5 * level * level - 162.5 * level + 2220);
        }
        return base + Math.round(player.getExp() * player.getExpToLevel());
    }
}
