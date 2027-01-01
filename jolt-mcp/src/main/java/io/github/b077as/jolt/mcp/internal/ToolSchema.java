package io.github.b077as.jolt.mcp.internal;

import io.github.b077as.jolt.mcp.Describe;

import java.lang.annotation.Annotation;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The JSON Schema of a tool's arguments, made from its record, and the check of what an agent sent against it. A component is
 * required unless it is {@code Optional} or annotated with an annotation named {@code Nullable} (from any library).
 */
public final class ToolSchema {

    private ToolSchema() {
    }

    public static Map<String, Object> of(Class<? extends Record> record) {
        return object(record, new HashSet<>());
    }

    public static Map<String, Object> empty() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", new LinkedHashMap<>());
        schema.put("additionalProperties", false);
        return schema;
    }

    private static Map<String, Object> object(Class<?> record, Set<Class<?>> inside) {
        if (!record.isRecord()) {
            throw new IllegalArgumentException(record.getName() + " is not a record");
        }
        if (!inside.add(record)) {
            throw new IllegalArgumentException(record.getName() + " contains itself, which a tool's arguments cannot");
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (RecordComponent component : record.getRecordComponents()) {
            Map<String, Object> property = new LinkedHashMap<>(schema(component.getGenericType(), inside, record, component));
            Describe describe = component.getAccessor().getAnnotation(Describe.class);
            if (describe == null) {
                describe = component.getAnnotation(Describe.class);
            }
            if (describe != null) {
                property.put("description", describe.value());
            }
            properties.put(component.getName(), property);
            if (component.getType().isPrimitive() || component.getType() != Optional.class && !isNullable(component)) {
                required.add(component.getName());
            }
        }
        inside.remove(record);
        Map<String, Object> schema = empty();
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        return schema;
    }

    private static boolean isNullable(RecordComponent component) {
        return hasNullable(component.getAnnotations()) || hasNullable(component.getAnnotatedType().getAnnotations())
                || hasNullable(component.getAccessor().getAnnotations());
    }

    private static boolean hasNullable(Annotation[] annotations) {
        return Arrays.stream(annotations).anyMatch(a -> a.annotationType().getSimpleName().equals("Nullable"));
    }

    private static Map<String, Object> schema(Type type, Set<Class<?>> inside, Class<?> owner, RecordComponent component) {
        if (type instanceof WildcardType wildcard) {
            return schema(wildcard.getUpperBounds()[0], inside, owner, component);
        }
        if (type instanceof GenericArrayType array) {
            return Map.of("type", "array", "items", schema(array.getGenericComponentType(), inside, owner, component));
        }
        Class<?> raw = type instanceof ParameterizedType p ? (Class<?>) p.getRawType() : type instanceof Class<?> c ? c : null;
        Type[] arguments = type instanceof ParameterizedType p ? p.getActualTypeArguments() : new Type[0];
        if (raw == String.class || raw == CharSequence.class || raw == char.class || raw == Character.class) {
            return Map.of("type", "string");
        }
        if (raw == boolean.class || raw == Boolean.class) {
            return Map.of("type", "boolean");
        }
        if (raw == int.class || raw == Integer.class || raw == long.class || raw == Long.class || raw == short.class
                || raw == Short.class || raw == byte.class || raw == Byte.class || raw == BigInteger.class) {
            return Map.of("type", "integer");
        }
        if (raw == double.class || raw == Double.class || raw == float.class || raw == Float.class || raw == BigDecimal.class) {
            return Map.of("type", "number");
        }
        if (raw == UUID.class) {
            return Map.of("type", "string", "format", "uuid");
        }
        if (raw != null && (raw == java.net.URI.class || raw.getName().startsWith("java.time."))) {
            return Map.of("type", "string");
        }
        if (raw != null && raw.isEnum()) {
            return Map.of("type", "string", "enum", Arrays.stream(raw.getEnumConstants()).map(e -> ((Enum<?>) e).name()).toList());
        }
        if (raw == Optional.class && arguments.length == 1) {
            return schema(arguments[0], inside, owner, component);
        }
        if (raw != null && raw.isArray()) {
            return Map.of("type", "array", "items", schema(raw.getComponentType(), inside, owner, component));
        }
        if (raw != null && Collection.class.isAssignableFrom(raw) && arguments.length == 1) {
            return Map.of("type", "array", "items", schema(arguments[0], inside, owner, component));
        }
        if (raw != null && Map.class.isAssignableFrom(raw) && arguments.length == 2 && arguments[0] == String.class) {
            return Map.of("type", "object", "additionalProperties", schema(arguments[1], inside, owner, component));
        }
        if (raw != null && raw.isRecord() && arguments.length == 0) {
            return object(raw, inside);
        }
        throw new IllegalArgumentException(owner.getName() + "." + component.getName() + ": a tool argument cannot be a "
                + type.getTypeName() + " (use text, numbers, booleans, enums, records, lists or maps with text keys)");
    }

    /**
     * What is wrong with {@code value} for {@code schema}, in words for the agent, or {@code null} if nothing is. {@code path} is
     * the argument's name, empty for the arguments as a whole.
     */
    public static String problem(Map<?, ?> schema, Object value, String path) {
        String name = path.isEmpty() ? "the arguments" : "'" + path + "'";
        switch ((String) schema.get("type")) {
            case "string" -> {
                if (!(value instanceof String text)) {
                    return name + " must be text";
                }
                if (schema.get("enum") instanceof List<?> allowed && !allowed.contains(text)) {
                    return name + " must be one of " + allowed;
                }
            }
            case "boolean" -> {
                if (!(value instanceof Boolean)) {
                    return name + " must be true or false";
                }
            }
            case "integer" -> {
                if (!(value instanceof Number number) || number.doubleValue() != Math.rint(number.doubleValue())) {
                    return name + " must be a whole number";
                }
                if (isOutOfRange(number)) {
                    return name + " is out of range";
                }
            }
            case "number" -> {
                if (!(value instanceof Number number)) {
                    return name + " must be a number";
                }
                if (isOutOfRange(number)) {
                    return name + " is out of range";
                }
            }
            case "array" -> {
                if (!(value instanceof List<?> items)) {
                    return name + " must be a list";
                }
                for (int i = 0; i < items.size(); i++) {
                    Object item = items.get(i);
                    if (item == null) {
                        return "'" + path + "[" + i + "]' must not be null";
                    }
                    String problem = problem((Map<?, ?>) schema.get("items"), item, path + "[" + i + "]");
                    if (problem != null) {
                        return problem;
                    }
                }
            }
            default -> {
                if (!(value instanceof Map<?, ?> map)) {
                    return name + " must be an object";
                }
                return members(schema, map, path);
            }
        }
        return null;
    }

    /** A JSON number too large for a double is read as infinity, which no argument can hold. */
    private static boolean isOutOfRange(Number number) {
        return Double.isInfinite(number.doubleValue());
    }

    private static String members(Map<?, ?> schema, Map<?, ?> map, String path) {
        String prefix = path.isEmpty() ? "" : path + ".";
        Map<?, ?> properties = (Map<?, ?>) schema.get("properties");
        if (schema.get("required") instanceof List<?> required) {
            for (Object key : required) {
                if (map.get(key) == null) {
                    return "missing argument '" + prefix + key + "'";
                }
            }
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Map<?, ?> expected = properties != null ? (Map<?, ?>) properties.get(entry.getKey())
                    : (Map<?, ?>) schema.get("additionalProperties");
            if (expected == null) {
                return "unknown argument '" + prefix + entry.getKey() + "'"
                        + (properties == null || properties.isEmpty() ? " (there are none)" : "; known: " + properties.keySet());
            }
            // a record's optional member may be null; a map has no optional members, so its values may not, as in a list
            if (entry.getValue() == null && properties == null) {
                return "'" + prefix + entry.getKey() + "' must not be null";
            }
            if (entry.getValue() != null) {
                String problem = problem(expected, entry.getValue(), prefix + entry.getKey());
                if (problem != null) {
                    return problem;
                }
            }
        }
        return null;
    }
}
