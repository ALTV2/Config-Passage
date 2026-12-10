package dev.configpassage.core.environment;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет схему настроек и обход реальных каталогов, включая выбор целей, исключения и ссылки. */
class EnvironmentFilesTest {
    @TempDir Path project;
    private static final String YAML = "environments: {dev: dev, test: test, prod: prod}\n";
    private static final Runnable CHECK = () -> {};

    /** Настройки разрешают произвольные имена, абсолютные корни и ещё не созданные каталоги. */
    @Test
    void readsSettingsWithoutAccessingDirectories() {
        String yaml = "environments:\n  local: 'folder one'\n  'stage 2': '" + project.resolve("outside") + "'\nexclude: []";
        EnvironmentConfig config = EnvironmentConfig.parse(yaml, project);

        assertEquals(List.of("local", "stage 2"), List.copyOf(config.environments().keySet()));
        assertEquals(project.resolve("folder one"), config.environments().get("local"));
        assertEquals(project.resolve("outside"), config.environments().get("stage 2"));
        assertThrows(IllegalArgumentException.class, () -> EnvironmentFiles.scan(config, "local", List.of("stage 2"), CHECK));
    }

    /** Без настройки действует прежняя заглушка, явно указанная строка сохраняется дословно. */
    @Test
    void readsPlaceholderAsYamlString() {
        assertEquals("TODO MOCK", EnvironmentConfig.parse(YAML, project).placeholder());
        assertEquals("false", EnvironmentConfig.parse(YAML + "placeholder: 'false'", project).placeholder());
        assertEquals("", EnvironmentConfig.parse(YAML + "placeholder: ''", project).placeholder());

        for (String value : List.of("false", "null", "42", "{}", "[]"))
            assertThrows(IllegalArgumentException.class, () -> EnvironmentConfig.parse(YAML + "placeholder: " + value, project));
    }

    /** Диагностика указывает на неправильную схему, пересечение корней, повтор имени или маску с выходом из корня. */
    @Test
    void rejectsInvalidSettings() {
        for (String invalid : List.of("", "environments: {}", "environments: [dev, test]",
                "environments: {dev: 42}", "environments: {dev: a, dev: b}",
                "environments: {dev: a, test: a/../a}", "environments: {dev: a, test: a/b}",
                YAML + "exclude: bad", YAML + "exclude: [42]", YAML + "exclude: ['../config.yaml']",
                YAML + "exclude: ['/config.yaml']", YAML + "excludes: []", YAML + "exclude: [abc"))
            assertThrows(IllegalArgumentException.class, () -> EnvironmentConfig.parse(invalid, project), invalid);
    }

    /** Объединение по пути различает одноимённые файлы в подкаталогах. Лишние цели не добавляются и не удаляются. */
    @Test
    void discoversReferenceFilesAndMarksMissingTargets() throws IOException {
        EnvironmentConfig config = setup();

        for (String file : List.of("dev/app.yaml", "dev/x/app.yaml", "dev/x/y/z/SETTINGS.YML", "dev/notes.properties",
                "test/app.yaml", "prod/x/app.yaml", "test/target-only.yaml", "prod/unrelated.yaml")) write(file);
        List<EnvironmentFile> rows = EnvironmentFiles.scan(config, "dev", List.of("test", "prod"), CHECK);

        assertEquals(List.of("app.yaml", "x/app.yaml", "x/y/z/SETTINGS.YML"),
                rows.stream().map(EnvironmentFile::relativePath).toList());
        assertEquals(project.resolve("dev/app.yaml"), rows.getFirst().reference());
        assertEquals(Map.of("test", project.resolve("test/app.yaml")), rows.getFirst().targets());
        assertEquals(Map.of("prod", project.resolve("prod/x/app.yaml")), rows.get(1).targets());
        assertTrue(rows.getLast().targets().isEmpty());
        Path missing = config.file("test", rows.getLast().relativePath());

        assertEquals(project.resolve("test/x/y/z/SETTINGS.YML"), missing);
        assertFalse(Files.exists(missing.getParent()));
    }

    /** Если IDEA открыла проект через ссылку, файлы сохраняют тот же путь и видят несохранённые буферы. */
    @Test
    void retainsProjectAliasButChecksPhysicalRoots() throws IOException {
        setup();
        write("dev/nested/file.yml");
        write("test/nested/file.yml");
        Path alias = project.resolve("project-link");
        createTestLink(alias, project);
        createTestLink(project.resolve("dev/inner-link"), project.resolve("test"));
        EnvironmentConfig config = EnvironmentConfig.parse(YAML, alias);
        List<EnvironmentFile> rows = EnvironmentFiles.scan(config, "dev", List.of("test"), CHECK);

        assertEquals(1, rows.size());
        assertEquals(alias.resolve("dev/nested/file.yml"), rows.getFirst().reference());
        assertEquals(alias.resolve("test/nested/file.yml"), rows.getFirst().targets().get("test"));
        assertEquals(alias.resolve("test/new.yml"), config.file("test", "new.yml"));
        EnvironmentConfig same = EnvironmentConfig.parse("environments: {dev: dev, same: project-link/dev}", project);

        assertThrows(IllegalArgumentException.class, () -> EnvironmentFiles.scan(same, "dev", List.of("same"), CHECK));
    }

    /** Проверяет исключения файлов и деревьев, а также нулевую глубину маски с двойной звёздочкой. */
    @Test
    void appliesExclusionsRelativeToEachRoot() throws IOException {
        setup();
        EnvironmentConfig config = EnvironmentConfig.parse(YAML + """
                exclude:
                  - private/
                  - '**/secret.yaml'
                  - 'svc/**/local?.yml'
                  - './top.yaml'
                  - '*.bak.yaml'
                """, project);

        for (String path : List.of("private/a.yml", "nested/private/a.yml", "secret.yaml", "nested/secret.yaml",
                "svc/local1.yml", "svc/a/b/local2.yml", "top.yaml", "nested/top.yaml", "x/v.bak.yaml",
                "x/svc/local1.yml", "visible.yaml")) write("dev/" + path);
        List<EnvironmentFile> rows = EnvironmentFiles.scan(config, "dev", List.of("test"), CHECK);

        assertEquals(List.of("nested/top.yaml", "visible.yaml", "x/svc/local1.yml"),
                rows.stream().map(EnvironmentFile::relativePath).toList());
    }

    /** Выбор требует хотя бы одну существующую цель и исключает повторение контуров. */
    @Test
    void validatesSelectionAndSupportsCancellation() throws IOException {
        EnvironmentConfig config = setup();

        for (List<String> targets : List.of(List.<String>of(), List.of("dev"), List.of("test", "test"), List.of("unknown")))
            assertThrows(IllegalArgumentException.class, () -> EnvironmentFiles.scan(config, "dev", targets, CHECK));
        assertThrows(CancellationException.class, () -> EnvironmentFiles.scan(config, "dev", List.of("test"),
                () -> { throw new CancellationException(); }));
    }

    /** Ссылки и циклы в эталоне пропускаются. Целевая ссылка или обычный файл вместо каталога блокируют запись. */
    @Test
    void rejectsUnsafeDestinationsAndSkipsLinksInReference() throws IOException {
        EnvironmentConfig config = setup();
        write("dev/live/config.yml");
        createTestLink(project.resolve("dev/cycle"), project.resolve("dev"));
        createTestLink(project.resolve("dev/alias.yml"), project.resolve("dev/live/config.yml"));
        assertEquals(1, EnvironmentFiles.scan(config, "dev", List.of("test"), CHECK).size());
        createTestLink(project.resolve("test/live"), project.resolve("prod"));
        assertThrows(IllegalArgumentException.class, () -> EnvironmentFiles.scan(config, "dev", List.of("test"), CHECK));
        assertThrows(IllegalArgumentException.class, () -> config.file("test", "live/config.yml"));
    }

    /** Проверяет обычный файл на месте каталога и выход из корня, даже когда пользователю недоступны ссылки. */
    @Test
    void rejectsInvalidTargetPaths() throws IOException {
        EnvironmentConfig config = setup();
        write("test/live");
        assertThrows(IllegalArgumentException.class, () -> config.file("test", "live/config.yml"));
        assertThrows(IllegalArgumentException.class, () -> config.file("test", "../dev/live/config.yml"));
        assertThrows(IllegalArgumentException.class, () -> config.file("test", project.resolve("file.yml").toString()));
    }

    /** Разные имена не разрешают дважды изменять один физический файл при наличии жёсткой ссылки. */
    @Test
    void rejectsAliasedFilesAcrossEnvironments() throws IOException {
        EnvironmentConfig config = setup();
        Path file = write("dev/file.yml");
        try {
            Files.createLink(project.resolve("prod/file.yml"), file);
        } catch (UnsupportedOperationException | FileSystemException unsupported) {
            Assumptions.abort("Том не разрешил создать тестовую жёсткую ссылку: " + unsupported);
        }
        assertThrows(IllegalArgumentException.class, () -> EnvironmentFiles.scan(config, "dev", List.of("test", "prod"), CHECK));
    }

    /** Путь от диска и путь от корня текущего тома Windows не являются вложенными путями целевого контура. */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void rejectsDriveRelativeAndRootedWindowsPaths() throws IOException {
        EnvironmentConfig config = setup();

        for (String name : List.of("C:other.yaml", "\\other.yaml"))
            assertThrows(IllegalArgumentException.class, () -> config.file("test", name));
    }

    /** Проверки ссылок пропускаются только если текущая файловая система или права запрещают их создание. */
    private static void createTestLink(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | FileSystemException unsupported) {
            Assumptions.abort("Том или права пользователя не разрешили создать тестовую символическую ссылку: " + unsupported);
        }
    }

    /** Создаёт на диске только корневые каталоги трёх тестовых контуров. */
    private EnvironmentConfig setup() throws IOException {
        for (String name : List.of("dev", "test", "prod")) Files.createDirectory(project.resolve(name));
        return EnvironmentConfig.parse(YAML, project);
    }

    /** Создаёт тестовый файл вместе с его родительскими каталогами. */
    private Path write(String relative) throws IOException {
        Path file = project.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "key: value\n");
    }
}
