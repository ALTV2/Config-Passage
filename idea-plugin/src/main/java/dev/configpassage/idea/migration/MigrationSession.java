package dev.configpassage.idea.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.core.environment.EnvironmentFile;
import dev.configpassage.core.environment.EnvironmentFiles;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

/**
 * Неизменяемое направление одной миграции. Оба интерфейса используют одни и те же корни,
 * исключения и правила для всех проверок, включая перечитывание после частичной записи.
 *
 * @param config настройки проекта на момент запуска
 * @param reference имя эталонного контура
 * @param targets имена целей в порядке вкладок или столбцов
 * @param additions в каком месте новой ветки запрашивать решение
 */
public record MigrationSession(EnvironmentConfig config, String reference, List<String> targets, AdditionMode additions) {
    /** Сохраняет порядок контуров независимо от последующих изменений настроек. */
    public MigrationSession {
        targets = List.copyOf(targets);
        if (targets.isEmpty()) throw new IllegalArgumentException("Выберите хотя бы один целевой контур");
    }

    /** {@return файлы эталона после исключений и проверки, что пути разных контуров не совпадают} */
    public List<EnvironmentFile> files(Runnable check) {
        return EnvironmentFiles.scan(config, reference, targets, check);
    }

    /** Очередь путей различает пустой эталон и ситуацию, когда все контуры актуальны. */
    public record Queue(List<String> paths, boolean emptyReference) {}

    /** Для режима по файлам хранит только пути. Полные снимки нужны лишь при открытии очередного файла. */
    public Queue queue(boolean reorder, Runnable check) {
        List<EnvironmentFile> files = files(check);
        List<String> paths = new ArrayList<>();
        for (EnvironmentFile file : files) {
            check.run();
            if (file.targets().size() < targets.size() || needsReview(file.relativePath(), reorder, check))
                paths.add(file.relativePath());
        }
        return new Queue(List.copyOf(paths), files.isEmpty());
    }

    /** Показывает ошибку при открытии соответствующего файла. Отмена прерывает проверку всей очереди. */
    private boolean needsReview(String path, boolean reorder, Runnable check) {
        try {
            return new FileReview(this, path, check).needsMigration(reorder);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (IllegalArgumentException | IllegalStateException error) {
            return true;
        }
    }
}
