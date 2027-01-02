package dev.nixoly.nixlib.config.yaml;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.resolver.Resolver;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class YamlReader {

    private YamlReader() {}

    private static Yaml yaml(boolean mergeDuplicates, boolean asWritten) {
        LoaderOptions options = new LoaderOptions();
        options.setMaxAliasesForCollections(64);
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setAllowDuplicateKeys(mergeDuplicates);
        SafeConstructor constructor = mergeDuplicates
                ? new MergingConstructor(options, asWritten)
                : new ConfigConstructor(options, asWritten);
        DumperOptions dumper = new DumperOptions();
        return new Yaml(constructor, new Representer(dumper), dumper, options, new ConfigResolver());
    }

    public static Map<String, Object> read(String yamlString) {
        if (yamlString == null || yamlString.isBlank()) {
            return new LinkedHashMap<>();
        }
        return readWith(yamlString, yaml(false, false));
    }

    public static Map<String, Object> read(Reader reader) {
        return read(textOf(reader));
    }

    public static Map<String, Object> readMergingDuplicates(String yamlString) {
        if (yamlString == null || yamlString.isBlank()) {
            return new LinkedHashMap<>();
        }
        return readWith(yamlString, yaml(true, false));
    }

    public static Map<String, Object> readMergingDuplicates(Reader reader) {
        return readMergingDuplicates(textOf(reader));
    }

    public static Map<String, Object> readAsWritten(String yamlString, boolean mergeDuplicates) {
        if (yamlString == null || yamlString.isBlank()) {
            return new LinkedHashMap<>();
        }
        return readWith(yamlString, yaml(mergeDuplicates, true));
    }

    public static Map<String, Object> readAsWritten(Reader reader, boolean mergeDuplicates) {
        return readAsWritten(textOf(reader), mergeDuplicates);
    }

    /** Where a yaml error is, such as {@code " at line 4, column 9"}, without quoting the file. Empty when the error has no position. */
    public static String position(RuntimeException error) {
        return error instanceof MarkedYAMLException marked ? position(marked.getProblemMark()) : "";
    }

    static String position(Mark mark) {
        return mark == null ? "" : " at line " + (mark.getLine() + 1) + ", column " + (mark.getColumn() + 1);
    }

    private static String textOf(Reader reader) {
        StringWriter text = new StringWriter();
        try {
            reader.transferTo(text);
        } catch (IOException e) {
            throw new YAMLException(e);
        }
        return text.toString();
    }

    private static Map<String, Object> readWith(String text, Yaml yaml) {
        Object loaded;
        try {
            loaded = yaml.load(text);
        } catch (RuntimeException e) {
            throw YamlSyntaxException.of(e, text);
        }
        if (loaded == null) {
            return new LinkedHashMap<>();
        }
        if (!(loaded instanceof Map<?, ?> map)) {
            throw new IllegalStateException("root yaml node is not a mapping");
        }
        LinkedHashMap<String, Object> out = new LinkedHashMap<>(map.size());
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            out.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return out;
    }

    private static final class ConfigResolver extends Resolver {

        private static final Pattern DECIMAL_OR_HEX_INT =
                Pattern.compile("^(?:[-+]?(?:0|[1-9][0-9_]*)|[-+]?0x_*[0-9a-fA-F][0-9a-fA-F_]*)$");
        private static final Pattern PLAIN_FLOAT = Pattern.compile(
                "^(?:[-+]?(?:[0-9][0-9_]*)?\\.[0-9][0-9_]*(?:[eE][-+]?[0-9]+)?"
                        + "|[-+]?[0-9][0-9_]*(?:\\.[0-9_]*)?[eE][-+]?[0-9]+"
                        + "|[-+]?\\.(?:inf|Inf|INF)|\\.(?:nan|NaN|NAN))$");

        @Override
        protected void addImplicitResolvers() {
            addImplicitResolver(Tag.BOOL, BOOL, "yYnNtTfFoO");
            addImplicitResolver(Tag.INT, DECIMAL_OR_HEX_INT, "-+0123456789");
            addImplicitResolver(Tag.FLOAT, PLAIN_FLOAT, "-+0123456789.");
            addImplicitResolver(Tag.MERGE, MERGE, "<");
            addImplicitResolver(Tag.NULL, NULL, "~nN\0");
            addImplicitResolver(Tag.NULL, EMPTY, null);
        }
    }

    private static class ConfigConstructor extends SafeConstructor {

        private final boolean asWritten;

        ConfigConstructor(LoaderOptions options, boolean asWritten) {
            super(options);
            this.asWritten = asWritten;
        }

        @Override
        protected Object constructObject(Node node) {
            rejectRecursion(node);
            Object value = super.constructObject(node);
            if (asWritten && value != null && node instanceof ScalarNode scalar && scalar.isPlain()
                    && !scalar.getValue().equals(value.toString())) {
                return new PlainScalar(value, scalar.getValue());
            }
            return value;
        }

        @Override
        protected void constructMapping2ndStep(MappingNode node, Map<Object, Object> mapping) {
            stringKeys(node);
            super.constructMapping2ndStep(node, mapping);
        }

        static void stringKeys(Node node) {
            rejectRecursion(node);
            if (node instanceof SequenceNode sequence) {
                for (Node item : sequence.getValue()) {
                    stringKeys(item);
                }
                return;
            }
            if (!(node instanceof MappingNode mapping)) {
                return;
            }
            for (NodeTuple tuple : mapping.getValue()) {
                Node key = tuple.getKeyNode();
                if (Tag.MERGE.equals(key.getTag())) {
                    stringKeys(tuple.getValueNode());
                } else if (key instanceof ScalarNode) {
                    key.setTag(Tag.STR);
                }
            }
        }

        private static void rejectRecursion(Node node) {
            if (node.isTwoStepsConstruction()) {
                throw YamlSyntaxException.at(node.getStartMark(), "found a recursive anchor");
            }
        }
    }

    private static final class MergingConstructor extends ConfigConstructor {

        MergingConstructor(LoaderOptions options, boolean asWritten) {
            super(options, asWritten);
        }

        @Override
        protected Map<Object, Object> constructMapping(MappingNode node) {
            Map<Object, Object> mapping = createDefaultMap(node.getValue().size());
            constructMapping2ndStep(node, mapping);
            return mapping;
        }

        @Override
        protected void constructMapping2ndStep(MappingNode node, Map<Object, Object> mapping) {
            stringKeys(node);
            Map<Object, Object> inherited = new LinkedHashMap<>();
            Map<Object, Object> own = new LinkedHashMap<>();
            for (NodeTuple tuple : node.getValue()) {
                Node keyNode = tuple.getKeyNode();
                Object value = constructObject(tuple.getValueNode());
                if (Tag.MERGE.equals(keyNode.getTag())) {
                    inherit(inherited, value);
                    continue;
                }
                Object key = constructObject(keyNode);
                own.put(key, own.containsKey(key) ? mergeValues(own.get(key), value) : value);
            }
            mapping.putAll(inherited);
            mapping.putAll(own);
        }

        private static void inherit(Map<Object, Object> inherited, Object source) {
            if (source instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    inherited.putIfAbsent(entry.getKey(), entry.getValue());
                }
            } else if (source instanceof List<?> list) {
                for (Object item : list) {
                    inherit(inherited, item);
                }
            }
        }

        @SuppressWarnings("unchecked")
        private static Object mergeValues(Object existing, Object incoming) {
            if (existing == null) return incoming;
            if (incoming == null) return existing;
            if (existing instanceof Map<?, ?> left && incoming instanceof Map<?, ?> right) {
                Map<Object, Object> merged = new LinkedHashMap<>((Map<Object, Object>) left);
                for (Map.Entry<?, ?> entry : right.entrySet()) {
                    Object key = entry.getKey();
                    merged.put(key, merged.containsKey(key)
                            ? mergeValues(merged.get(key), entry.getValue())
                            : entry.getValue());
                }
                return merged;
            }
            List<Object> merged = new ArrayList<>();
            if (existing instanceof List<?> list) {
                merged.addAll((List<Object>) list);
            } else {
                merged.add(existing);
            }
            if (incoming instanceof List<?> list) {
                merged.addAll((List<Object>) list);
            } else {
                merged.add(incoming);
            }
            return merged;
        }
    }
}
