package dev.configpassage.idea.migration;

import com.intellij.openapi.command.UndoConfirmationPolicy;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.project.Project;
import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.idea.migration.ComparedPair.Result;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Координирует сравнение одного относительного пути и применение решений ко всем его целям одной командой IDEA. */
public final class FileReview {
    private final EnvironmentConfig config;
    private final String relativePath;
    private final String referenceName;
    private final EditorSnapshot reference;
    private final Map<String, ComparedPair> pairs;

    /** Фиксирует снимки в порядке целей из диалога выбора контуров. */
    private FileReview(EnvironmentConfig config, String relativePath, String referenceName,
                       EditorSnapshot reference, Map<String, ComparedPair> pairs) {
        this.config = config;
        this.relativePath = relativePath;
        this.referenceName = referenceName;
        this.reference = reference;
        this.pairs = Collections.unmodifiableMap(pairs);
    }

    /** В режиме по файлам новая ветка по-прежнему заполняется одним решением. */
    public static FileReview read(EnvironmentConfig config, String relativePath, String reference,
                                  List<String> targets, Runnable check) {
        return read(config, relativePath, reference, targets, AdditionMode.BLOCKS, check);
    }

    /**
     * Читает эталон один раз и строит независимый план для каждого выбранного контура.
     *
     * @param config корни контуров и общие правила миграции
     * @param relativePath общий путь файла относительно корней
     * @param reference имя эталонного контура
     * @param targets имена целей в порядке выбора
     * @param mode граница ручного решения в выбранном интерфейсе
     * @param check проверка отмены во время чтения и сравнения
     * @return снимок сравнения, по которому затем применяются подтверждённые решения
     */
    public static FileReview read(EnvironmentConfig config, String relativePath, String reference,
                                  List<String> targets, AdditionMode mode, Runnable check) {
        check.run();
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("Выберите хотя бы один целевой контур");
        }

        Path sourcePath = config.file(reference, relativePath);
        EditorSnapshot source = EditorSnapshot.capture(sourcePath);
        Set<Path> paths = new HashSet<>(Set.of(sourcePath));
        Map<String, ComparedPair> pairs = new LinkedHashMap<>();
        for (String target : targets) {
            check.run();
            Path path = config.file(target, relativePath);
            pairs.put(target, readTarget(source, reference, target, path, paths, config.fields(), mode, check));
        }

        FileReview review = new FileReview(config, relativePath, reference, source, pairs);
        review.register(new BatchPaths());
        return review;
    }

    /** Исключает повторный путь и добавляет имя целевого контура к диагностике чтения или разбора. */
    private static ComparedPair readTarget(EditorSnapshot source, String reference, String name, Path path,
                                           Set<Path> paths, EnvironmentConfig.Fields settings, AdditionMode mode, Runnable check) {
        if (!paths.add(path)) {
            throw new IllegalArgumentException("Повторяется путь контура: " + path);
        }
        try {
            return ComparedPair.read(source, path, settings, mode, check);
        } catch (YamlDocument.LocatedProblem error) {
            throw error.problem.at(MigrationPlan.REFERENCE_LABEL.equals(error.location) ? reference : name);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(name + " · " + ex.getMessage(), ex);
        }
    }

    /** {@return путь файла от корня контура, общий для эталона и всех целей} */
    public String relativePath() {
        return relativePath;
    }

    /** {@return неизменяемое сопоставление имён целевых контуров и планов в порядке выбора} */
    public Map<String, ComparedPair> pairs() {
        return pairs;
    }

    /** {@return требуется ли хотя бы одной цели создание файла, изменение структуры или выбранного порядка} */
    public boolean needsMigration(boolean reorder) {
        return pairs.values().stream().anyMatch(pair -> pair.target() == null || pair.plan().needsMigration(reorder));
    }

    /**
     * Повторно проверяет снимки всех целей перед первой записью и группирует изменения для команды Undo.
     *
     * @param project проект, которому принадлежит команда редактора
     * @param results подтверждённый предпросмотр каждого целевого контура
     * @throws IllegalStateException если файл успел измениться или содержит нерешённые добавления
     */
    public void apply(Project project, Map<String, Result> results) {
        applyAll(project, Map.of(this, results));
    }

    /** Без подтверждения незавершённый пакет не попадёт в команду записи. */
    public static void applyAll(Project project, Map<FileReview, Map<String, Result>> batch) {
        applyAll(project, batch, 0);
    }

    /**
     * Применяет подтверждённые результаты всех файлов одной командой IDEA с общей отменой.
     * Все пути, версии буферов и права повторно проверяются под блокировкой до первого изменения.
     *
     * @param project открытый проект, в историю которого попадёт команда
     * @param batch по каждому файлу результаты всех его контуров, включая неизменённые
     * @param confirmedPending число нерешённых вопросов из подтверждения, для полной записи всегда ноль
     * @throws IllegalStateException если результат устарел, недоступен для записи или не соответствует подтверждению
     */
    public static void applyAll(Project project, Map<FileReview, Map<String, Result>> batch, int confirmedPending) {
        if (batch.isEmpty()) return;
        if (pending(batch) != confirmedPending) throw new IllegalStateException("Проверьте оставшиеся решения перед записью");
        String label = batch.size() == 1 ? batch.keySet().iterator().next().relativePath : "файлов: " + batch.size();

        WriteCommandAction.writeCommandAction(project)
                .withName("Config Propagation · " + label)
                .withGlobalUndo()
                .withUndoConfirmationPolicy(UndoConfirmationPolicy.DO_NOT_REQUEST_CONFIRMATION)
                .run(() -> {
                    BatchPaths paths = new BatchPaths();
                    List<Result> updates = new ArrayList<>();
                    batch.forEach((review, results) -> review.prepare(results, paths, updates));
                    new TargetWrites().applyAll(updates);
                });
    }

    /** Считает вопросы по всем целям из самого предпросмотра, независимо от видимости строк в интерфейсе. */
    public static int pending(Map<FileReview, Map<String, Result>> batch) {
        return batch.values().stream().flatMap(targets -> targets.values().stream())
                .mapToInt(result -> result.preview().unresolved()).sum();
    }

    /** Добавляет в журнал только изменения. Неизменившиеся цели тоже проходят проверку актуальности. */
    private void prepare(Map<String, Result> results, BatchPaths paths, List<Result> updates) {
        if (results == null || !results.keySet().equals(pairs.keySet()))
            throw new IllegalArgumentException(relativePath + " · подготовьте все целевые контуры");
        if (!reference.current(config.file(referenceName, relativePath))) throw stale(referenceName);

        pairs.forEach((name, pair) -> {
            Result result = results.get(name);
            validate(name, pair, result);
            if (result.changed()) updates.add(result);
        });
        register(paths);
    }

    /** Сверяет принадлежность результата текущей паре и доступность файла для записи. */
    private void validate(String name, ComparedPair pair, Result result) {
        if (result == null || result.pair() != pair) {
            throw new IllegalStateException(relativePath + " · " + name + " · нужен актуальный предпросмотр");
        }
        if (!pair.current(config.file(name, relativePath))) {
            throw stale(name);
        }

        String issue = result.issue().isEmpty() ? pair.writeIssue(result) : result.issue();
        if (!issue.isEmpty()) {
            throw new IllegalStateException(relativePath + " · " + name + " · " + issue);
        }
    }

    /** Сверяет все файлы с уже проверенными путями этой команды, включая эталоны соседних сервисов. */
    private void register(BatchPaths paths) {
        paths.add(reference.file().toNioPath(), reference);
        for (ComparedPair pair : pairs.values()) paths.add(pair.path(), pair.target());
    }

    /** Возвращает ошибку с именем контура, который требуется перечитать после внешней правки. */
    private IllegalStateException stale(String name) {
        return new IllegalStateException(name + " · файл изменился после сравнения: " + relativePath);
    }
}
