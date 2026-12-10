package dev.configpassage.idea.migration;

import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.core.environment.EnvironmentFile;
import dev.configpassage.core.environment.EnvironmentFiles;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

/**
 * Файлы, для которых требуется действие, в том числе просмотр ошибки сравнения.
 *
 * @param paths относительные пути в порядке показа в окне
 * @param emptyReference не найдено ни одного подходящего YAML в эталоне
 */
public record MigrationQueue(List<String> paths, boolean emptyReference) {
    /**
     * Отбирает файлы по текущим буферам IDEA. Снимки сохраняются только для открытого пользователем пути.
     *
     * @param config настройки каталогов и исключений
     * @param reference имя эталонного контура
     * @param targets выбранные целевые контуры
     * @param reorder учитывать файлы с одним лишь изменением порядка
     * @param check проверка отмены при обходе каталогов и разборе YAML
     * @return очередь для выбранного направления миграции
     */
    public static MigrationQueue scan(EnvironmentConfig config, String reference, List<String> targets,
                                      boolean reorder, Runnable check) {
        List<EnvironmentFile> files = EnvironmentFiles.scan(config, reference, targets, check);
        List<String> paths = new ArrayList<>();
        for (EnvironmentFile file : files) {
            check.run();
            if (file.targets().size() < targets.size()
                    || needsReview(config, file.relativePath(), reference, targets, reorder, check)) {
                paths.add(file.relativePath());
            }
        }
        return new MigrationQueue(List.copyOf(paths), files.isEmpty());
    }

    /** Оставляет в очереди ошибочный путь для показа диагностики. Отмену пользователя передаёт вызывающему коду. */
    private static boolean needsReview(EnvironmentConfig config, String path, String reference,
                                       List<String> targets, boolean reorder, Runnable check) {
        try {
            return FileReview.read(config, path, reference, targets, check).needsMigration(reorder);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (IllegalArgumentException | IllegalStateException error) {
            return true;
        }
    }
}
