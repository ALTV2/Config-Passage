package dev.configpassage.core.environment;

import dev.configpassage.core.environment.EnvironmentConfig.Fields;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Проверяет обмен между формой и YAML без привязки каталогов к компьютеру автора. */
final class EnvironmentFieldsTest {
    @TempDir Path project;

    /** Порядок контуров, обратные слеши, спецсимволы и тип строки сохраняются после записи. */
    @Test
    void roundTripsFormFields() {
        Map<String, String> directories = new LinkedHashMap<>();
        directories.put("test: east", "./Тест #1");
        directories.put("null", "production");
        directories.put("false", "windows\\config");
        List<String> masks = List.of("**/*.local.yml", "config #1.yaml", "./app.yaml");

        for (String text : List.of("", "123", "false", "null", " # TODO ", "mock\nline 2\n", "\"ключ\" 🚀")) {
            Fields fields = new Fields(directories, masks, text);
            EnvironmentConfig config = EnvironmentConfig.parse(fields.yaml(), project);
            assertEquals(fields, config.fields());
            assertEquals(List.copyOf(directories.keySet()), List.copyOf(config.environments().keySet()));
            assertTrue(config.excludes("dir/service.local.yml"));
        }
    }

    /** Заполненная форма проходит все проверки, которые применяются при ручном вводе YAML. */
    @Test
    void rejectsOverlappingRootsAndInvalidMasks() {
        Fields overlapping = new Fields(Map.of("a", "project", "b", "project/sub"), List.of(), "");
        Fields badMask = new Fields(Map.of("a", "a"), List.of("../outside"), "mock");
        for (Fields fields : List.of(overlapping, badMask)) {
            assertThrows(IllegalArgumentException.class, () -> EnvironmentConfig.parse(fields.yaml(), project));
        }
    }
}
