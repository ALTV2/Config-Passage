package dev.configpassage.idea.ui.table.model;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.idea.migration.ComparedPair.Result;
import dev.configpassage.idea.migration.FileReview;
import dev.configpassage.idea.ui.table.model.TargetDecisions.Draft;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.Function;

/**
 * Готовит к записи все активные файлы, в том числе скрытые поиском или фильтром.
 * @param results проверенные версии документов по файлам и именам целевых контуров
 * @param operations перечень изменений для итогового подтверждения пользователем
 */
public record PreparedBatch(Map<FileReview, Map<String, Result>> results, List<String> operations) {
    /**
     * Фиксирует решения в потоке интерфейса до запуска фоновой задачи.
     * @param files все файлы с изменениями, включая скрытые фильтром
     * @param reorder сохранить порядок общих узлов эталона
     * @return отложенная проверка, принимающая функцию отмены и не обращающаяся к Swing
     */
    public static Function<Runnable, PreparedBatch> snapshot(List<ComparedFile> files, boolean reorder) {
        Map<FileReview, Map<String, Draft>> batch = new LinkedHashMap<>();
        for (ComparedFile file : files) {
            Map<String, Draft> targets = new LinkedHashMap<>();
            for (TargetDecisions target : file.targets()) targets.put(target.name(), target.snapshot());
            batch.put(file.review(), targets);
        }
        return check -> prepare(batch, reorder, check);
    }

    /** Проверяет содержимое файла, кодировку и доступ к записи до показа итогового подтверждения. */
    private static PreparedBatch prepare(Map<FileReview, Map<String, Draft>> files, boolean reorder, Runnable check) {
        Map<FileReview, Map<String, Result>> results = new LinkedHashMap<>();
        List<String> operations = new ArrayList<>();
        files.forEach((review, targets) -> {
            Map<String, Result> prepared = new LinkedHashMap<>();
            targets.forEach((name, draft) -> {
                check.run();
                String location = name + " / " + review.relativePath();
                Result result = validate(draft, location, reorder, check);
                if (result.changed()) {
                    String note = draft.edits().isEmpty() ? "" : "   ·   изменены существующие значения";
                    operations.add(action(result, draft) + "   " + location + note);
                }
                prepared.put(name, result);
            });
            results.put(review, prepared);
        });
        return new PreparedBatch(results, operations);
    }

    /** Оставляет в сообщении путь и контур ошибки. Запрос отмены передаёт без подмены ошибкой файла. */
    private static Result validate(Draft draft, String location, boolean reorder, Runnable check) {
        try {
            Result result = draft.preview(reorder, check);
            if (!result.issue().isEmpty()) throw new IllegalStateException(result.issue());
            return result;
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (IllegalArgumentException | IllegalStateException error) {
            throw new IllegalStateException(location + " · " + error.getMessage(), error);
        }
    }

    /** Отдельно отмечает файлы с удалениями, даже если у них были и ручные решения. */
    private static String action(Result result, Draft draft) {
        if (result.pair().target() == null) return "Создать";
        boolean deletes = result.pair().plan().hasAutomaticChanges(false)
                || draft.decisions().values().stream().anyMatch(value -> value.choice() == Choice.DELETE);
        return deletes ? "Обновить с удалениями" : "Обновить";
    }
}
