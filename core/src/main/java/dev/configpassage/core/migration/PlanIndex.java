package dev.configpassage.core.migration;

import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.yaml.YamlKeys;
import dev.configpassage.core.yaml.embedded.EmbeddedYaml;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Результат однократного сопоставления двух документов. Порядок обхода нужен для сборки снизу вверх,
 * а индекс решений позволяет получить узел для локального сравнения без повторного обхода дерева.
 * Путь решения содержит исходные индексы цели, путь строки таблицы — индексы эталона.
 */
final class PlanIndex {
    private final List<ComparedNode> traversal = new ArrayList<>();
    private final Map<String, ComparedNode> decisions = new HashMap<>();
    private final List<Change> changes;
    private final boolean editFields;
    private boolean hasDeletions;
    private boolean changesWithReorder;

    /**
     * Строит индекс без рекурсии. В стек сначала попадают последние дети, поэтому строки выходят в порядке эталона.
     *
     * @param root пара корневых узлов, в том числе для двух пустых файлов
     * @param editFields разрешить изменение отдельных полей в новой копии эталона
     * @param placeholder текст заглушки для повторного сопоставления списков
     * @param check прерывает обход, если пользователь закрыл окно или запустил новое сравнение
     */
    PlanIndex(ComparedNode root, boolean editFields, String placeholder, Runnable check) {
        this.editFields = editFields;
        YamlKeys keys = new YamlKeys();
        EmbeddedYaml embedded = new EmbeddedYaml();
        ChangeDetails details = new ChangeDetails();
        List<Change> additions = new ArrayList<>();
        Deque<ComparedNode> pending = new ArrayDeque<>(List.of(root));

        while (!pending.isEmpty()) {
            check.run();
            ComparedNode node = pending.pop();
            node.compare(keys, embedded, editFields, placeholder, check).reversed().forEach(pending::push);
            register(node, details, additions, check);
        }
        changes = List.copyOf(additions);
    }

    /** Запоминает автоматические операции отдельно от добавлений, чтобы переключение порядка не запускало новый обход. */
    private void register(ComparedNode node, ChangeDetails details, List<Change> additions, Runnable check) {
        traversal.add(node);
        hasDeletions |= node.hasAutomaticChange(false);
        changesWithReorder |= node.hasAutomaticChange(true);
        if (!requiresDecision(node)) return;

        additions.add(details.describe(node, check));
        decisions.put(node.path, node);
    }

    /** В режиме копии доступны листья, при обычной миграции достаточно решения для всей новой ветки. */
    boolean requiresDecision(ComparedNode node) {
        return editFields ? node.editableLeaf() : node.isAddition();
    }

    /** {@return есть ли удаление или перестановка с учётом текущей настройки порядка} */
    boolean hasAutomaticChanges(boolean reorder) {
        return hasDeletions || reorder && changesWithReorder;
    }

    /** {@return доступные решения в порядке обхода эталона, без привязки к фильтрам интерфейса} */
    List<Change> changes() {
        return changes;
    }

    /** {@return узел решения по пути цели или null для параметра, который недоступен для изменения} */
    ComparedNode decision(String path) {
        return decisions.get(path);
    }

    /** {@return внутренний порядок сборки от листьев к корню без копирования списка для каждого предпросмотра} */
    List<ComparedNode> bottomUp() {
        return traversal.reversed();
    }

    /** Читает только значения по путям, которые потребовались соседним контурам той же строки. */
    Map<String, String> existingValues(Set<String> paths, Runnable check) {
        return ExistingValues.select(traversal, paths, check);
    }
}
