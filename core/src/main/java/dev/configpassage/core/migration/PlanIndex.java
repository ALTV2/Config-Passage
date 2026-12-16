package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.ArrayRemoval;
import dev.configpassage.core.migration.MigrationPlan.Change;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Результат однократного сопоставления двух документов. Порядок обхода нужен для сборки снизу вверх,
 * а индекс решений позволяет получить узел для локального сравнения без повторного обхода дерева.
 * Путь решения содержит исходные индексы цели, путь строки таблицы — индексы эталона.
 */
final class PlanIndex {
    private final List<ComparedNode> traversal = new ArrayList<>();
    private final Map<String, ComparedNode> decisions = new LinkedHashMap<>();
    private final List<Change> changes;
    private final AdditionMode mode;
    private final ArrayRemoval arrayRemoval;
    private boolean hasDeletions;
    private boolean changesWithReorder;

    /**
     * Строит индекс без рекурсии. В стек сначала попадают последние дети, поэтому строки выходят в порядке эталона.
     *
     * @param root пара корневых узлов, в том числе для двух пустых файлов
     * @param mode граница решения для новых веток и полей копии
     * @param arrayRemoval правило только для непарных элементов существующих массивов
     * @param placeholder текст заглушки для повторного сопоставления списков
     * @param fields индекс существующих значений запрошенных строк таблицы
     * @param check прерывает обход, если пользователь закрыл окно или запустил новое сравнение
     */
    PlanIndex(ComparedNode root, AdditionMode mode, ArrayRemoval arrayRemoval,
              String placeholder, ExistingValues fields, Runnable check) {
        this.mode = Objects.requireNonNull(mode);
        this.arrayRemoval = Objects.requireNonNull(arrayRemoval);
        NodeComparison comparison = new NodeComparison(placeholder, check);
        Deque<ComparedNode> pending = new ArrayDeque<>(List.of(root));

        while (!pending.isEmpty()) {
            check.run();
            ComparedNode node = pending.pop();
            comparison.expand(node, mode == AdditionMode.KEYS, inheritsReference() || fields.needsContents(node));
            node.referenceOrder().reversed().forEach(pending::push);
            fields.collect(node, check);
            register(node);
        }
        ChangeDetails details = new ChangeDetails();
        changes = decisions.values().stream().map(node -> details.describe(node, check)).toList();
    }

    /** Запоминает автоматические операции отдельно от ручных решений, чтобы переключение порядка не запускало новый обход. */
    private void register(ComparedNode node) {
        // Как и удалённые поля объекта, такие элементы не участвуют в сборке итогового документа.
        if (node.isRemoval() && arrayRemoval == ArrayRemoval.AUTO) {
            hasDeletions = true;
            return;
        }
        traversal.add(node);
        hasDeletions |= node.hasAutomaticChange(false);
        changesWithReorder |= node.hasAutomaticChange(true);
        if (requiresDecision(node)) decisions.put(node.path, node);
    }

    /** {@return заполняются ли поля новой копии из эталона до выбора пользователем} */
    boolean inheritsReference() { return mode == AdditionMode.COPY; }

    /** В режиме подтверждения спрашиваем о каждом непарном элементе. Для добавлений действует свой режим. */
    private boolean requiresDecision(ComparedNode node) {
        if (node.isRemoval()) return arrayRemoval == ArrayRemoval.CONFIRM;
        return node.editableLeaf() && (inheritsReference() || node.isAddition());
    }

    /** {@return есть ли удаление полей или элементов, перестановка или изменение отступов} */
    boolean hasAutomaticChanges(boolean reorder) { return hasDeletions || reorder && changesWithReorder; }

    /** {@return доступные решения в порядке обхода эталона, без привязки к фильтрам интерфейса} */
    List<Change> changes() { return changes; }

    /** {@return узел решения по пути цели или null для параметра, который недоступен для изменения} */
    ComparedNode decision(String path) { return decisions.get(path); }

    /** {@return корень этого дерева, в том числе после раскрытия одинаковых вложенных документов} */
    ComparedNode root() { return traversal.getFirst(); }

    /**
     * Повторно использует готовое сопоставление списков и объектов. Дополнительный обход с разбором литералов
     * нужен только для пути внутри совпадающего текста, который обычный план мог пропустить целиком.
     */
    PlanIndex forTable(ExistingValues fields, String placeholder, Runnable check) {
        for (ComparedNode node : traversal) {
            check.run();
            if (node.editableLeaf() && fields.needsContents(node)) {
                ComparedNode copy = ComparedNode.root(root().reference, root().target);
                return new PlanIndex(copy, mode, arrayRemoval, placeholder, fields, check);
            }
            fields.collect(node, check);
        }
        return this;
    }

    /** При замене всей ветки пропускает её внутренние решения. Сброс ветки вернёт их без повторного ввода. */
    List<ComparedNode> activeNodes(Set<String> replacements, Runnable check) {
        if (replacements.isEmpty()) return traversal.reversed();
        List<ComparedNode> active = new ArrayList<>();
        // Обход в глубину хранит всю ветку подряд. Возвращение на уровень замены завершает её.
        int replacedDepth = Integer.MAX_VALUE;
        for (ComparedNode node : traversal) {
            check.run();
            if (node.depth > replacedDepth) continue;
            active.add(node);
            replacedDepth = replacements.contains(node.path) ? node.depth : Integer.MAX_VALUE;
        }
        return active.reversed();
    }
}
