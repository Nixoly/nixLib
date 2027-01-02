package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.yaml.PlainScalar;

import java.lang.reflect.Array;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class TypeCoercion {

    private TypeCoercion() {}

    public static Optional<Object> coerce(Object value, Class<?> target) {
        if (value == null) return Optional.empty();
        if (value instanceof PlainScalar scalar) {
            Optional<Object> text = target == String.class || target.isEnum() ? coerce(scalar.text(), target) : Optional.empty();
            return text.isPresent() ? text : coerce(scalar.value(), target);
        }
        if (target.isInstance(value)) return Optional.of(value);

        if (target == String.class) {
            return Optional.of(String.valueOf(value));
        }
        if (target == Boolean.class || target == boolean.class) {
            return coerceBoolean(value).map(o -> o);
        }
        if (Number.class.isAssignableFrom(box(target))) {
            return coerceNumber(value, box(target));
        }
        if (target == Character.class || target == char.class) {
            String s = value.toString();
            return s.isEmpty() ? Optional.empty() : Optional.of(s.charAt(0));
        }
        if (target.isEnum()) {
            return coerceEnum(value, target);
        }
        if (List.class.isAssignableFrom(target)) {
            return Optional.of(toList(value));
        }
        if (Set.class.isAssignableFrom(target)) {
            return Optional.of(new LinkedHashSet<>(toList(value)));
        }
        if (Map.class.isAssignableFrom(target) && value instanceof Map<?, ?> m) {
            LinkedHashMap<Object, Object> out = new LinkedHashMap<>(m.size());
            for (Map.Entry<?, ?> e : m.entrySet()) out.put(e.getKey(), e.getValue());
            return Optional.of(out);
        }
        return Optional.empty();
    }

    public static Optional<Object> coerce(Object value, Type type) {
        Class<?> raw = rawClass(type);
        if (raw == null) return Optional.ofNullable(value);
        Optional<Object> base = coerce(value, raw);
        if (base.isEmpty() || !(type instanceof ParameterizedType parameterized)) return base;
        Type[] args = parameterized.getActualTypeArguments();
        Object coerced = base.get();

        if (coerced instanceof Collection<?> col && args.length == 1 && needsElementWork(args[0])) {
            Collection<Object> out = coerced instanceof Set<?> ? new LinkedHashSet<>() : new ArrayList<>(col.size());
            if (!raw.isInstance(out)) return base;
            for (Object item : col) {
                if (item == null) {
                    out.add(null);
                    continue;
                }
                Optional<Object> element = coerce(item, args[0]);
                if (element.isEmpty()) return Optional.empty();
                out.add(element.get());
            }
            return Optional.of(out);
        }
        if (coerced instanceof Map<?, ?> map && args.length == 2
                && (needsElementWork(args[0]) || needsElementWork(args[1]))) {
            LinkedHashMap<Object, Object> out = new LinkedHashMap<>(map.size());
            if (!raw.isInstance(out)) return base;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Optional<Object> key = coerce(entry.getKey(), args[0]);
                if (key.isEmpty()) return Optional.empty();
                Object entryValue = entry.getValue();
                if (entryValue == null) {
                    out.put(key.get(), null);
                    continue;
                }
                Optional<Object> converted = coerce(entryValue, args[1]);
                if (converted.isEmpty()) return Optional.empty();
                out.put(key.get(), converted.get());
            }
            return Optional.of(out);
        }
        return base;
    }

    private static boolean needsElementWork(Type type) {
        Class<?> raw = rawClass(type);
        return raw != null && raw != Object.class;
    }

    private static Class<?> rawClass(Type type) {
        if (type instanceof Class<?> c) return c;
        if (type instanceof ParameterizedType p && p.getRawType() instanceof Class<?> c) return c;
        if (type instanceof WildcardType w && w.getUpperBounds().length == 1) return rawClass(w.getUpperBounds()[0]);
        return null;
    }

    private static Class<?> box(Class<?> c) {
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == float.class) return Float.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        return c;
    }

    private static Optional<Boolean> coerceBoolean(Object v) {
        if (v instanceof Boolean b) return Optional.of(b);
        if (v instanceof Number n) return Optional.of(n.intValue() != 0);
        String s = v.toString().trim().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "true", "yes", "on", "1"  -> Optional.of(true);
            case "false", "no", "off", "0" -> Optional.of(false);
            default -> Optional.empty();
        };
    }

    private static Optional<Object> coerceNumber(Object v, Class<?> target) {
        Number num;
        if (v instanceof Number n) {
            num = n;
        } else {
            String s = v.toString().trim().replace("_", "");
            try {
                num = Long.parseLong(s);
            } catch (NumberFormatException notIntegral) {
                try {
                    num = Double.parseDouble(s);
                } catch (NumberFormatException ignored) {
                    return Optional.empty();
                }
            }
        }
        if (target == Integer.class) return integral(num, Integer.MIN_VALUE, Integer.MAX_VALUE).<Object>map(Long::intValue);
        if (target == Long.class)    return integral(num, Long.MIN_VALUE, Long.MAX_VALUE).<Object>map(l -> l);
        if (target == Short.class)   return integral(num, Short.MIN_VALUE, Short.MAX_VALUE).<Object>map(Long::shortValue);
        if (target == Byte.class)    return integral(num, Byte.MIN_VALUE, Byte.MAX_VALUE).<Object>map(Long::byteValue);
        if (target == Double.class)  return Optional.of(num.doubleValue());
        if (target == Float.class)   return Optional.of(num.floatValue());
        return Optional.of(num);
    }

    private static Optional<Long> integral(Number num, long min, long max) {
        if (num instanceof Double || num instanceof Float) {
            double d = num.doubleValue();
            if (Double.isNaN(d) || d < min || d > max) return Optional.empty();
            return Optional.of((long) d);
        }
        if (num instanceof java.math.BigInteger big) {
            if (big.bitLength() > 63) return Optional.empty();
        }
        long l = num.longValue();
        if (l < min || l > max) return Optional.empty();
        return Optional.of(l);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Optional<Object> coerceEnum(Object v, Class<?> target) {
        String s = v.toString().trim();
        for (Object constant : target.getEnumConstants()) {
            if (((Enum<?>) constant).name().equalsIgnoreCase(s)) {
                return Optional.of(constant);
            }
        }
        String normalized = s.toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        try {
            return Optional.of(Enum.valueOf((Class<Enum>) target, normalized));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    private static List<Object> toList(Object v) {
        if (v instanceof Collection<?> c) return new ArrayList<>(c);
        if (v.getClass().isArray()) {
            int length = Array.getLength(v);
            List<Object> out = new ArrayList<>(length);
            for (int i = 0; i < length; i++) out.add(Array.get(v, i));
            return out;
        }
        List<Object> single = new ArrayList<>(1);
        single.add(v);
        return single;
    }
}
