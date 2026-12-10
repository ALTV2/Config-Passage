package dev.configpassage.core.environment;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Файлы одного сервиса, найденные по одному пути внутри контуров.
 *
 * @param relativePath единый путь с разделителем {@code /}, относительно корня каждого контура
 * @param reference существующий файл эталона
 * @param targets существующие файлы по именам целевых контуров; пропуск означает, что файл нужно создать
 */
public record EnvironmentFile(String relativePath, Path reference, Map<String, Path> targets) {
    /** Фиксирует найденные цели в порядке выбора пользователя. */
    public EnvironmentFile {
        targets = Collections.unmodifiableMap(new LinkedHashMap<>(targets));
    }
}
