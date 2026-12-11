package dev.configpassage.core.yaml.embedded;

import dev.configpassage.core.yaml.JavaScriptValues;
import dev.configpassage.core.yaml.YamlDocument.Node;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Распознаёт один статический объект или массив в скрипте конфигурации.
 * Текст до и после данных принадлежит целевому контуру. Скрипт никогда не исполняется.
 */
public final class JavaScriptConfig implements EmbeddedDocument {
    private static final String ID = "[a-zA-Z_$][a-zA-Z_$0-9]*+";
    private static final String BINDING = "(?:(?:window|globalThis)(?:\\." + ID + ")++|module\\.exports)";
    private static final String GAP = "(?:\\s++|//[^\\r\\n]*+|/\\*(?s:.*?)\\*/)*+";
    private static final Pattern HEAD = Pattern.compile(GAP + "(?:(?:(?:const|let|var)\\s+(?<name>" + ID
            + ")|" + BINDING + ")\\s*=|export\\s+default\\b)" + GAP + "(?=[{\\[])");
    private static final Pattern TAIL = Pattern.compile(GAP + ";?" + GAP + "(?:" + BINDING
            + "\\s*=\\s*(?<name>" + ID + ")" + GAP + ";?" + GAP + ")?");

    private final String prefix, suffix;
    private final JavaScriptValues values;

    /** Запоминает границы объекта, определённые парсером, включая переводы строк и комментарии обёртки. */
    private JavaScriptConfig(String text, int start, JavaScriptValues values) {
        this.values = values;
        prefix = text.substring(0, start);
        suffix = text.substring(start + values.length());
    }

    /** Проверяет только начало блока для выбора подсветки, в том числе во время незавершённого ввода. */
    public static boolean recognizes(String text) {
        return HEAD.matcher(text).lookingAt();
    }

    /** Возвращает null при динамическом выражении, лишней инструкции или присваивании другой переменной. */
    static JavaScriptConfig parse(String text, Runnable check) {
        Matcher head = HEAD.matcher(text);
        if (!head.lookingAt()) return null;

        try {
            JavaScriptValues values = JavaScriptValues.read(text.substring(head.end()), check);
            JavaScriptConfig script = new JavaScriptConfig(text, head.end(), values);
            Matcher tail = TAIL.matcher(script.suffix);
            if (!tail.matches()) return null;
            String name = tail.group("name");
            if (name == null) return script;
            String separator = script.suffix.substring(0, tail.start("name"));
            boolean separated = separator.indexOf(';') >= 0 || separator.indexOf('\n') >= 0;
            return separated && name.equals(head.group("name")) ? script : null;
        } catch (IOException invalid) {
            return null;
        }
    }

    /** {@return данные объекта, с которыми работает сравнение YAML} */
    @Override public Node root() {
        return values.root();
    }

    /** Печатает только данные, оставляя объявление переменной и публикацию в window без изменений. */
    @Override public String replaceRoot(Node root, Runnable check) {
        return prefix + values.render(root, check) + suffix;
    }
}
