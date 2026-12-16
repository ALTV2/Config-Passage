package dev.configpassage.idea.migration;

import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlLayout;
import dev.configpassage.idea.migration.ComparedPair.Result;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Хранит снимки одного файла во всех контурах и проверяет их актуальность перед общей записью. */
public final class FileReview {
    private final MigrationSession session;
    private final String relativePath;
    private final EditorSnapshot reference;
    private final Map<String, ComparedPair> pairs;

    /**
     * Фиксирует эталон один раз на файл. Имена и реальные пути проверяются до показа решений
     * и повторно перед записью, чтобы изменение файлов извне не привело к потере данных.
     * @param session направление миграции с правилами выбранного интерфейса
     * @param relativePath общий для всех контуров путь от корня
     * @param check проверка отмены при чтении и сравнении
     */
    public FileReview(MigrationSession session, String relativePath, Runnable check) {
        check.run();
        this.session = session;
        this.relativePath = relativePath;
        Path source = path(session.reference());
        reference = EditorSnapshot.capture(source);
        YamlLayout layout = new YamlLayout(session.reference(), reference.text(), check);

        Set<Path> paths = new HashSet<>(Set.of(source));
        Map<String, ComparedPair> targets = new LinkedHashMap<>();
        for (String name : session.targets()) {
            check.run();
            Path target = path(name);
            if (!paths.add(target)) throw new IllegalArgumentException("Повторяется путь контура: " + target);
            targets.put(name, readTarget(layout, name, target, check));
        }
        pairs = Collections.unmodifiableMap(targets);
        register(new BatchPaths());
    }

    /** Каждый раз проверяет путь от корня контура, в том числе перед записью нового файла. */
    private Path path(String name) { return session.config().file(name, relativePath); }

    /** Привязывает диагностику чтения или разбора YAML к тому контуру, где возникла ошибка. */
    private ComparedPair readTarget(YamlLayout layout, String name, Path path, Runnable check) {
        try {
            return ComparedPair.read(reference, layout, path, session, check);
        } catch (YamlDocument.LocatedProblem error) {
            throw error.problem.at(name);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(name + " · " + ex.getMessage(), ex);
        }
    }

    /** {@return путь файла от корня контура, общий для эталона и всех целей} */
    public String relativePath() { return relativePath; }

    /** {@return неизменяемое сопоставление имён целевых контуров и планов в порядке выбора} */
    public Map<String, ComparedPair> pairs() { return pairs; }

    /** {@return требуется ли хотя бы одной цели создание файла, изменение структуры или выбранного порядка} */
    public boolean needsMigration(boolean reorder) {
        return pairs.values().stream().anyMatch(pair -> pair.target() == null || pair.plan().needsMigration(reorder));
    }

    /** Добавляет в журнал только изменения. Неизменившиеся цели тоже проходят проверку актуальности. */
    void prepare(Map<String, Result> results, BatchPaths paths, List<Result> updates) {
        if (results == null || !results.keySet().equals(pairs.keySet()))
            throw new IllegalArgumentException(relativePath + " · подготовьте все целевые контуры");
        if (!reference.current(path(session.reference()))) throw stale(session.reference());

        pairs.forEach((name, pair) -> {
            Result result = results.get(name);
            validate(name, pair, result);
            if (result.changed()) updates.add(result);
        });
        register(paths);
    }

    /** Сверяет принадлежность результата текущей паре и доступность файла для записи. */
    private void validate(String name, ComparedPair pair, Result result) {
        if (result == null || result.pair() != pair)
            throw new IllegalStateException(relativePath + " · " + name + " · нужен актуальный предпросмотр");
        if (!pair.current(path(name))) throw stale(name);

        String issue = result.issue().isEmpty() ? pair.writeIssue(result) : result.issue();
        if (!issue.isEmpty()) throw new IllegalStateException(relativePath + " · " + name + " · " + issue);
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
