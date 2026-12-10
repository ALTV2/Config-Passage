package dev.configpassage.core.environment;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Точка входа для поиска пар файлов по настройкам контуров. */
public final class EnvironmentFiles {
    /** Корни выбираются независимо при каждом запуске миграции. */
    private EnvironmentFiles() {}

    /**
     * Перечисляет файлы из эталона и ищет их по относительному пути в каждой цели. Символические ссылки
     * в дереве эталона не обходятся. Отсутствующий целевой файл допускается для последующего создания.
     *
     * @param config настройки контуров и исключения проекта
     * @param reference имя эталона
     * @param targets имена целевых контуров в порядке выбора
     * @param check проверка отмены перед чтением каталогов и файлов
     * @return строки сравнения, отсортированные по относительному пути с разделителем {@code /}
     * @throws IllegalArgumentException при пересечении контуров, недоступном каталоге или ошибке чтения
     */
    public static List<EnvironmentFile> scan(EnvironmentConfig config, String reference, List<String> targets, Runnable check) {
        if (targets.isEmpty()) throw new IllegalArgumentException("Выберите хотя бы один целевой контур");
        check.run();

        try {
            Path source = config.root(reference);
            Map<String, Path> roots = targetRoots(config, reference, source, targets, check);
            return new ReferenceTree(config, source, roots, check).discover();
        } catch (IOException ex) {
            throw new IllegalArgumentException("Не удалось просканировать контуры: " + ex.getMessage(), ex);
        }
    }

    /** Сверяет физические каталоги, но сохраняет для IDEA исходный путь, по которому открыт проект. */
    private static Map<String, Path> targetRoots(EnvironmentConfig config, String reference, Path source,
                                                 List<String> targets, Runnable check) throws IOException {
        Map<String, Path> roots = new LinkedHashMap<>();
        Map<String, Path> physicalRoots = new HashMap<>();
        physicalRoots.put(reference, source.toRealPath());

        for (String name : targets) {
            check.run();
            Path root = config.root(name);
            Path physical = root.toRealPath();
            EnvironmentPaths.requireSeparate(physicalRoots, name, physical);
            physicalRoots.put(name, physical);
            roots.put(name, root);
        }

        return roots;
    }
}
