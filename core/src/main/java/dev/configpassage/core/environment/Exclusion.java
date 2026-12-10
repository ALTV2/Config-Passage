package dev.configpassage.core.environment;

import java.util.regex.Pattern;

/** Маска относительного пути с разделителем «/». Одиночное имя совпадает на любой глубине. */
final class Exclusion {
    private final Pattern pattern;

    /** Преобразует *, ? и ** в регулярное выражение. Остальные символы имеют буквальное значение. */
    Exclusion(String value) {
        if (value.startsWith("/") || value.contains("\\"))
            throw new IllegalArgumentException("Укажите относительную маску с разделителем /: " + value);
        boolean anchored = value.startsWith("./");
        String mask = anchored ? value.substring(2) : value;
        if (mask.endsWith("/")) mask = mask.substring(0, mask.length() - 1);
        for (String part : mask.split("/", -1))
            if (part.isEmpty() || part.equals(".") || part.equals(".."))
                throw new IllegalArgumentException("Некорректная маска exclude: " + value);

        StringBuilder regex = new StringBuilder(!anchored && !mask.contains("/") ? "(?:.*/)?" : "");
        appendGlob(mask, regex);
        pattern = Pattern.compile(regex.toString(), Pattern.DOTALL);
    }

    /** Преобразует фрагменты маски в выражение, сохраняя совпадение на любой глубине и звёздочки внутри одного имени. */
    private static void appendGlob(String mask, StringBuilder regex) {
        for (int i = 0; i < mask.length(); i++) {
            if (mask.startsWith("**/", i)) {
                regex.append("(?:.*/)?");
                i += 2;
            } else if (mask.startsWith("**", i)) {
                regex.append(".*");
                i++;
            } else {
                char ch = mask.charAt(i);
                switch (ch) {
                    case '*' -> regex.append("[^/]*");
                    case '?' -> regex.append("[^/]");
                    default -> regex.append(Pattern.quote(String.valueOf(ch)));
                }
            }
        }
    }

    /** Проверяет путь с нормализованными разделителями относительно корня контура. */
    boolean matches(String relativePath) {
        return pattern.matcher(relativePath).matches();
    }
}
