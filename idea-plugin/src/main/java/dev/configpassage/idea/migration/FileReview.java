package dev.configpassage.idea.migration;

import com.intellij.openapi.command.UndoConfirmationPolicy;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.project.Project;
import dev.configpassage.core.environment.EnvironmentConfig;
import java.io.IOException;
import java.nio.file.Files;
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

    /**
     * Читает эталон один раз и строит независимый план для каждого выбранного контура.
     *
     * @param config корни контуров и текст заглушки
     * @param relativePath общий путь файла относительно корней
     * @param reference имя эталонного контура
     * @param targets имена целей в порядке выбора
     * @param check проверка отмены во время чтения и сравнения
     * @return снимок сравнения, по которому затем применяются подтверждённые решения
     */
    public static FileReview read(EnvironmentConfig config, String relativePath, String reference,
                                  List<String> targets, Runnable check) {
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
            pairs.put(target, readTarget(source, target, path, paths, config.placeholder(), check));
        }

        FileReview review = new FileReview(config, relativePath, reference, source, pairs);
        review.checkAliases();
        return review;
    }

    /** Исключает повторный путь и добавляет имя целевого контура к диагностике чтения или разбора. */
    private static ComparedPair readTarget(EditorSnapshot source, String name, Path path, Set<Path> paths,
                                           String placeholder, Runnable check) {
        if (!paths.add(path)) {
            throw new IllegalArgumentException("Повторяется путь контура: " + path);
        }
        try {
            return ComparedPair.read(source, path, placeholder, check);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(name + " · " + ex.getMessage(), ex);
        }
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
    public void apply(Project project, Map<String, ComparedPair.Result> results) {
        if (!results.keySet().equals(pairs.keySet())) {
            throw new IllegalArgumentException("Подготовьте все целевые контуры");
        }

        WriteCommandAction.writeCommandAction(project)
                .withName("Config Propagation · " + relativePath)
                .withGlobalUndo()
                .withUndoConfirmationPolicy(UndoConfirmationPolicy.DO_NOT_REQUEST_CONFIRMATION)
                .run(() -> applyChecked(results));
    }

    /** Проверяет все снимки под блокировкой IDEA и передаёт журналу только готовые к записи результаты. */
    private void applyChecked(Map<String, ComparedPair.Result> results) {
        if (!reference.current(config.file(referenceName, relativePath))) {
            throw stale(referenceName);
        }
        pairs.forEach((name, pair) -> validate(name, pair, results.get(name)));
        checkAliases();

        TargetWrites writes = new TargetWrites();
        try {
            for (String name : pairs.keySet()) {
                ComparedPair.Result result = results.get(name);
                if (result.changed()) {
                    writes.apply(result.pair(), result.preview().text());
                }
            }
        } catch (IOException | RuntimeException ex) {
            writes.rollback(ex);
            throw new IllegalStateException("Не удалось применить " + relativePath + ": " + ex.getMessage(), ex);
        }
    }

    /** Сверяет принадлежность результата текущей паре, полноту решений и доступность файла для записи. */
    private void validate(String name, ComparedPair pair, ComparedPair.Result result) {
        if (result == null || result.pair() != pair || result.preview().unresolved() != 0) {
            throw new IllegalStateException(name + " · завершите выбор для новых значений");
        }
        if (!pair.current(config.file(name, relativePath))) {
            throw stale(name);
        }

        String issue = result.issue().isEmpty() ? pair.writeIssue(result) : result.issue();
        if (!issue.isEmpty()) {
            throw new IllegalStateException(name + " · " + issue);
        }
    }

    /** На системах без атрибута unix:nlink проверяет, что физический файл не служит сразу двум контурам. */
    private void checkAliases() {
        Path source = reference.file().toNioPath();
        if (source.getFileSystem().supportedFileAttributeViews().contains("unix")) {
            return;
        }

        List<Path> existing = new ArrayList<>(List.of(source));
        try {
            for (ComparedPair pair : pairs.values()) {
                if (pair.target() != null) {
                    addDistinctFile(existing, pair.path());
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Не удалось проверить различие файлов: " + relativePath, ex);
        }
    }

    /** Сравнивает новый путь по идентичности файла, в том числе на NTFS с жёсткими ссылками. */
    private static void addDistinctFile(List<Path> existing, Path candidate) throws IOException {
        for (Path path : existing) {
            if (Files.isSameFile(path, candidate)) {
                throw new IllegalStateException("Один файл выбран в нескольких контурах: " + candidate);
            }
        }
        existing.add(candidate);
    }

    /** Возвращает ошибку с именем контура, который требуется перечитать после внешней правки. */
    private IllegalStateException stale(String name) {
        return new IllegalStateException(name + " · файл изменился после сравнения: " + relativePath);
    }
}
