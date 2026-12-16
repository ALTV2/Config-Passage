package dev.configpassage.core.environment;

import dev.configpassage.core.enums.ArrayRemoval;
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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.snakeyaml.engine.v2.api.Dump;
import org.snakeyaml.engine.v2.api.DumpSettings;
import org.snakeyaml.engine.v2.common.FlowStyle;
import org.snakeyaml.engine.v2.nodes.Tag;
import org.snakeyaml.engine.v2.schema.CoreSchema;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Корни контуров в порядке настроек и общие маски исключений относительно каждого корня. */
public final class EnvironmentConfig {
    private static final Set<String> SECTIONS = Set.of("environments", "exclude", "placeholder", "arrayRemoval");

    private final Map<String, Path> environments;
    private final List<Exclusion> exclusions;
    private final Fields fields;

    /**
     * Значения для редактирования без преобразования относительных путей в абсолютные.
     * Порядок контуров определяет их расположение на экране выбора.
     * @param directories имена контуров и пути в исходной записи пользователя
     * @param masks маски исключений, по одной на каждый элемент списка
     * @param placeholder произвольный текст, включая пустую строку
     * @param arrayRemoval правило для элементов, оставшихся только в целевом массиве
     */
    public record Fields(Map<String, String> directories, List<String> masks, String placeholder, ArrayRemoval arrayRemoval) {
        /** В настройках без явного правила каждое удаление из массива нужно подтвердить. */
        public Fields(Map<String, String> directories, List<String> masks, String placeholder) {
            this(directories, masks, placeholder, ArrayRemoval.CONFIRM);
        }

        /** Сохраняет независимую копию полей с исходным порядком элементов. */
        public Fields {
            directories = Collections.unmodifiableMap(new LinkedHashMap<>(directories));
            masks = List.copyOf(masks);
            Objects.requireNonNull(arrayRemoval);
        }

        /** Формирует YAML по той же схеме типов, что и при чтении, чтобы текст «false» остался строкой. */
        public String yaml() {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("environments", directories);
            values.put("exclude", masks);
            values.put("placeholder", placeholder);
            values.put("arrayRemoval", arrayRemoval.name().toLowerCase(Locale.ROOT));

            DumpSettings style = DumpSettings.builder().setSchema(new CoreSchema())
                    .setDefaultFlowStyle(FlowStyle.BLOCK).setIndentWithIndicator(true).setIndicatorIndent(2)
                    .setSplitLines(false).build();
            return new Dump(style).dumpToString(values);
        }
    }

    /** Проверяет корни и компилирует маски, оставляя исходные значения для повторного редактирования. */
    private EnvironmentConfig(Fields fields, Path projectRoot) {
        this.fields = fields;
        Map<String, Path> roots = new LinkedHashMap<>();
        fields.directories().forEach((name, directory) -> {
            Path path = projectRoot.resolve(directory).toAbsolutePath().normalize();
            EnvironmentPaths.requireSeparate(roots, name, path);
            roots.put(name, path);
        });
        environments = Collections.unmodifiableMap(roots);
        exclusions = fields.masks().stream().map(Exclusion::new).toList();
    }

    /** {@return настройки в исходной записи для заполнения формы без потери относительных путей} */
    public Fields fields() {
        return fields;
    }

    /**
     * Читает настройки без обращения к диску. Относительные пути разрешаются при разборе,
     * существование каталогов проверяется при запуске миграции.
     *
     * @param yaml текст настроек одного проекта IDEA
     * @param projectRoot корень проекта для относительных путей
     * @return проверенные контуры и общие правила миграции проекта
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

        Fields fields = new Fields(directories(settings.get("environments")),
                exclusions(settings.get("exclude")), placeholder(settings.get("placeholder")),
                arrayRemoval(settings.get("arrayRemoval")));
        return new EnvironmentConfig(fields, projectRoot);
    }

    /** Старые проекты запрашивают подтверждение. Опечатка в правиле блокирует сохранение настроек. */
    private static ArrayRemoval arrayRemoval(Entry section) {
        if (section == null) return ArrayRemoval.CONFIRM;
        Node value = section.value();
        String mode = string(value, "arrayRemoval").strip().toUpperCase(Locale.ROOT);
        try {
            return ArrayRemoval.valueOf(mode);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("arrayRemoval · укажите auto, confirm или keep (строка " + value.line + ")");
        }
    }

    /** Читает непустые имена и пути контуров в порядке исходного файла. */
    private static Map<String, String> directories(Entry section) {
        if (section == null || section.value().kind != Kind.MAP)
            throw new IllegalArgumentException("Укажите корневые каталоги в разделе environments");

        Map<String, String> paths = new LinkedHashMap<>();
        YamlKeys.entries(section.value()).forEach((name, entry) -> {
            if (name.isBlank()) throw new IllegalArgumentException("Пустое имя контура");
            paths.put(name, string(entry.value(), "Каталог контура " + name));
        });

        if (paths.isEmpty()) throw new IllegalArgumentException("Список environments пуст");
        return paths;
    }

    /** Читает необязательный список масок. Отсутствующий раздел разрешает все YAML-файлы. */
    private static List<String> exclusions(Entry section) {
        if (section == null) return List.of();
        if (section.value().kind != Kind.LIST)
            throw new IllegalArgumentException("exclude должен быть списком путей или масок");

        return section.value().children().stream().map(item -> string(item, "Маска exclude")).toList();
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
        return fields.placeholder();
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
