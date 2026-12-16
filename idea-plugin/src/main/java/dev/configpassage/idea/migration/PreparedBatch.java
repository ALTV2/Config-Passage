package dev.configpassage.idea.migration;

import com.intellij.openapi.command.UndoConfirmationPolicy;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.project.Project;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.idea.migration.ComparedPair.Draft;
import dev.configpassage.idea.migration.ComparedPair.Result;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

/**
 * Связывает подтверждение с конкретными результатами. Пользователь видит только изменяемые
 * файлы, но перед первой записью повторно проверяются все цели, включая неизменённые.
 */
public final class PreparedBatch {
    private final Map<FileReview, Map<String, Result>> files = new LinkedHashMap<>();
    private final List<String> operations = new ArrayList<>();

    /** Пакет собирают только фабрики из готовых результатов или из снимков таблицы. */
    private PreparedBatch() {}

    /** Для текущего файла предпросмотры уже рассчитаны на вкладках. Повторная сборка YAML не нужна. */
    public static PreparedBatch single(FileReview file, Map<String, Result> targets) {
        PreparedBatch batch = new PreparedBatch();
        batch.files.put(file, Map.copyOf(targets));
        targets.forEach((name, result) -> {
            if (result.changed()) batch.operations.add(name + " / " + file.relativePath());
        });
        return batch;
    }

    /** Проверяет содержимое файла, кодировку и доступ к записи до показа итогового подтверждения. */
    public static PreparedBatch prepare(Map<FileReview, Map<String, Draft>> drafts, boolean reorder, Runnable check) {
        PreparedBatch batch = new PreparedBatch();
        drafts.forEach((file, targets) -> {
            Map<String, Result> results = new LinkedHashMap<>();
            targets.forEach((name, draft) -> {
                check.run();
                String location = name + " / " + file.relativePath();
                Result result = validate(draft, location, reorder, check);
                if (result.changed()) batch.operations.add(operation(result, draft, location));
                results.put(name, result);
            });
            batch.files.put(file, results);
        });
        return batch;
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
    private static String operation(Result result, Draft draft, String location) {
        if (result.pair().target() == null) return "Создать   " + location;
        boolean deletes = result.pair().plan().hasAutomaticChanges(false)
                || draft.decisions().values().stream().anyMatch(value -> value.choice() == Choice.DELETE);
        String note = draft.edits().isEmpty() ? "" : "   ·   изменены существующие значения";
        return (deletes ? "Обновить с удалениями" : "Обновить") + "   " + location + note;
    }

    /** {@return есть ли реальные изменения, для которых нужна команда записи} */
    public boolean hasChanges() { return !operations.isEmpty(); }

    /** {@return список предстоящих операций в порядке файлов и целевых контуров} */
    public List<String> operations() { return List.copyOf(operations); }

    /** {@return число нерешённых вопросов из предпросмотра, включая скрытые фильтром строки} */
    public int pending() {
        return files.values().stream().flatMap(targets -> targets.values().stream())
                .mapToInt(result -> result.preview().unresolved()).sum();
    }

    /**
     * Проверяет версии буферов, пути и права под блокировкой до первой записи. Для всего пакета
     * создаётся одна команда Undo. Без подтверждения числа нерешённых вопросов частичная запись запрещена.
     * @param project проект IDEA, в котором пользователь начал миграцию
     * @param confirmedPending число вопросов из диалога подтверждения, для полной записи — ноль
     */
    public void apply(Project project, int confirmedPending) {
        if (files.isEmpty()) return;
        if (pending() != confirmedPending) throw new IllegalStateException("Проверьте оставшиеся решения перед записью");
        String label = files.size() == 1 ? files.keySet().iterator().next().relativePath() : "файлов: " + files.size();
        WriteCommandAction.writeCommandAction(project)
                .withName("Config Propagation · " + label)
                .withGlobalUndo()
                .withUndoConfirmationPolicy(UndoConfirmationPolicy.DO_NOT_REQUEST_CONFIRMATION)
                .run(() -> {
                    BatchPaths paths = new BatchPaths();
                    List<Result> updates = new ArrayList<>();
                    files.forEach((review, results) -> review.prepare(results, paths, updates));
                    new TargetWrites().applyAll(updates);
                });
    }
}
