package dev.nixoly.nixlib.config.yaml;

import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.reader.ReaderException;
import org.yaml.snakeyaml.reader.StreamReader;

import java.util.List;

final class YamlSyntaxException extends MarkedYAMLException {

    private static final List<String> KNOWN_PROBLEMS = List.of(
            "mapping values are not allowed here",
            "mapping keys are not allowed here",
            "sequence entries are not allowed here",
            "special characters are not allowed",
            "could not find expected ':'",
            "could not determine a constructor for the tag",
            "but found another document",
            "found unexpected end of stream",
            "found unexpected document separator",
            "found duplicate key",
            "found undefined alias",
            "found undefined tag handle",
            "found unknown escape character",
            "found a recursive anchor",
            "expected <block end>",
            "expected ',' or ']'",
            "expected ',' or '}'",
            "expected the node content",
            "expected '<document start>'",
            "expected a comment or a line break",
            "expected a mapping or list of mappings for merging",
            "expected alphabetic or numeric character",
            "expected chomping or indentation indicators",
            "expected escape sequence",
            "Global tag is not allowed",
            "Number of aliases for non-scalar nodes exceeds the specified max",
            "Nesting Depth exceeded max");

    private YamlSyntaxException(String context, Mark contextMark, String problem, Mark problemMark) {
        super(context, contextMark, problem, problemMark);
    }

    static YamlSyntaxException at(Mark mark, String problem) {
        return new YamlSyntaxException(null, null, problem, withoutText(mark));
    }

    static YamlSyntaxException of(RuntimeException error, String text) {
        if (error instanceof MarkedYAMLException marked) {
            return new YamlSyntaxException(marked.getContext(), withoutText(marked.getContextMark()),
                    withoutText(marked.getProblem()), withoutText(marked.getProblemMark()));
        }
        return new YamlSyntaxException(null, null, withoutText(String.valueOf(error.getMessage())),
                error instanceof ReaderException ? firstUnreadable(text) : null);
    }

    @Override
    public String getMessage() {
        String problem = getProblem() + YamlReader.position(getProblemMark());
        return getContext() == null ? problem : getContext() + YamlReader.position(getContextMark()) + ", " + problem;
    }

    @Override
    public String toString() {
        return getClass().getName() + ": " + getMessage();
    }

    private static String withoutText(String problem) {
        if (problem.contains("that cannot start any token")) {
            return "found a " + (problem.contains("(TAB)") ? "tab" : "character") + " that cannot start any token";
        }
        for (String known : KNOWN_PROBLEMS) {
            if (problem.startsWith(known)) {
                return known;
            }
        }
        return "unexpected content";
    }

    private static Mark withoutText(Mark mark) {
        return mark == null ? null : mark(mark.getLine(), mark.getColumn());
    }

    private static Mark firstUnreadable(String text) {
        int at = 0;
        while (at < text.length() && StreamReader.isPrintable(text.codePointAt(at))) {
            at = text.offsetByCodePoints(at, 1);
        }
        int line = (int) text.substring(0, at).chars().filter(c -> c == '\n').count();
        return mark(line, at - text.lastIndexOf('\n', at - 1) - 1);
    }

    private static Mark mark(int line, int column) {
        return new Mark("file", 0, line, column, new int[0], 0);
    }
}
