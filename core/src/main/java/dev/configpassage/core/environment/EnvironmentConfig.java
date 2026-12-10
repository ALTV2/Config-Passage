package dev.configpassage.core.environment;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import dev.configpassage.core.yaml.YamlKeys.Entry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.snakeyaml.engine.v2.nodes.Tag;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Корни контуров в порядке настроек и общие маски исключений относительно каждого корня. */
public final class EnvironmentConfig {
    private static final Set<String> SECTIONS = Set.of("environments", "exclude", "placeholder");

    private final Map<String, Path> environments;
    private final List<Exclusion> exclusions;
    private final String placeholder;

    /** Сохраняет проверенные настройки без обращения к файловой системе. */
    private EnvironmentConfig(Map<String, Path> environments, List<Exclusion> exclusions, String placeholder) {
        this.placeholder = placeholder;
        this.environments = Collections.unmodifiableMap(environments);
        this.exclusions = List.copyOf(exclusions);
    }

    /**
     * Читает настройки без обращения к диску. Относительные пути разрешаются при разборе,
     * существование каталогов проверяется при запуске миграции.
     *
     * @param yaml текст настроек одного проекта IDEA
     * @param projectRoot корень проекта для относительных путей
     * @return контуры, исключения и строковая заглушка в порядке, заданном пользователем
     * @throws IllegalArgumentException при ошибке YAML, неизвестном разделе или пересечении корней
     */
    public static EnvironmentConfig parse(String yaml, Path projectRoot) {
        Map<String, Entry> settings;
        try {
            settings = YamlKeys.entries(YamlDocument.parse(yaml, () -> {}).root);
        } catch (YamlDocument.Problem error) {
            throw error.at("Настройки контуров");
        }

        for (String key : settings.keySet()) {
            if (!SECTIONS.contains(key))
                throw new IllegalArgumentException("Неизвестный раздел настроек: " + key);
        }

        return new EnvironmentConfig(roots(settings.get("environments"), projectRoot),
                exclusions(settings.get("exclude")), placeholder(settings.get("placeholder")));
    }

    /** Разрешает каталоги относительно проекта и запрещает пустые имена и пересекающиеся пути. */
    private static Map<String, Path> roots(Entry section, Path projectRoot) {
        if (section == null || section.value().kind != Kind.MAP)
            throw new IllegalArgumentException("Укажите корневые каталоги в разделе environments");

        Map<String, Path> roots = new LinkedHashMap<>();
        YamlKeys.entries(section.value()).forEach((name, entry) -> {
            if (name.isBlank()) throw new IllegalArgumentException("Пустое имя контура");
            Path path = projectRoot.resolve(string(entry.value(), "Каталог контура " + name)).toAbsolutePath().normalize();
            EnvironmentPaths.requireSeparate(roots, name, path);
            roots.put(name, path);
        });

        if (roots.isEmpty()) throw new IllegalArgumentException("Список environments пуст");
        return roots;
    }

    /** Читает необязательный список масок. Отсутствующий раздел разрешает все YAML-файлы. */
    private static List<Exclusion> exclusions(Entry section) {
        if (section == null) return List.of();
        if (section.value().kind != Kind.LIST)
            throw new IllegalArgumentException("exclude должен быть списком путей или масок");

        return section.value().children().stream().map(item -> new Exclusion(string(item, "Маска exclude"))).toList();
    }

    /** Проверяет тип заглушки, сохраняя строку даже тогда, когда она пуста или выглядит как число. */
    private static String placeholder(Entry marker) {
        if (marker == null) return Choice.PLACEHOLDER_TEXT;
        if (!Tag.STR.getValue().equals(marker.value().tag))
            throw new IllegalArgumentException("placeholder · ожидается строка (строка " + marker.value().line + ")");
        return marker.value().value;
    }

    /** {@return текст строковой заглушки для всех целей этого проекта} */
    public String placeholder() {
        return placeholder;
    }

    /** {@return корневые пути всех настроенных контуров} */
    public Map<String, Path> environments() {
        return environments;
    }

    /** {@return исключён ли файл или каталог с указанным относительным путём} */
    boolean excludes(String relativePath) {
        return exclusions.stream().anyMatch(rule -> rule.matches(relativePath));
    }

    /** Проверяет строковое поле настроек и указывает строку при ошибке типа. */
    private static String string(Node node, String label) {
        if (!Tag.STR.getValue().equals(node.tag) || node.value.isBlank())
            throw new IllegalArgumentException(label + " · ожидается непустая строка (строка " + node.line + ")");
        return node.value;
    }

    /** Проверяет выбранный корень и сохраняет путь проекта, по которому IDEA открыла документ. */
    Path root(String name) {
        Path path = environments.get(name);
        if (path == null) throw new IllegalArgumentException("Неизвестный контур: " + name);
        if (!Files.isDirectory(path, NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Не найден каталог контура «" + name + "»: " + path);
        return path;
    }

    /**
     * Разрешает путь, повторно проверяя каталог контура и каждый существующий компонент перед записью.
     *
     * @param environment имя целевого контура
     * @param relativePath путь из очереди миграции относительно этого контура
     * @return путь к существующему либо новому файлу
     * @throws IllegalArgumentException если путь выходит из корня или содержит недопустимую ссылку
     */
    public Path file(String environment, String relativePath) {
        try {
            return EnvironmentPaths.checkedFile(root(environment), relativePath);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Не удалось проверить путь в контуре «" + environment + "»: " + relativePath, ex);
        }
    }
}
