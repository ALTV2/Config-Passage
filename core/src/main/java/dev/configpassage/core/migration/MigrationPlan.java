package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import dev.configpassage.core.yaml.YamlLayout;
import dev.configpassage.core.yaml.embedded.EmbeddedYaml;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * План переноса одного относительного файла в один контур. При создании сопоставляет узлы эталона
 * и цели, в том числе содержимое подходящих строковых литералов. Многократный вызов
 * {@link #preview} применяет текущий выбор к этому же сравнению и не записывает файл на диск.
 */
public final class MigrationPlan {
    /**
     * Добавление или редактируемое поле новой копии.
     *
     * @param path путь решения с исходными индексами цели
     * @param referencePath путь в эталоне для общего выбора в нескольких контурах
     * @param displayPath путь с подписями объектов для списка в интерфейсе
     * @param reference значение эталона, пригодное для ввода как самостоятельный YAML
     * @param referenceSnippet фрагмент с ключом поля, элемент списка или тело литерала
     * @param literalText следует ли трактовать ручной ввод как текст внутри литерала
     */
    public record Change(String path, String referencePath, String displayPath, String reference,
                         String referenceSnippet, boolean literalText) {}

    /**
     * Решение для одного пути и одного контура.
     *
     * @param choice источник итогового значения
     * @param yaml текст ручного ввода для {@link Choice#CUSTOM}
     * @param literalText следует ли записать введённый текст в литерал с сохранением переносов строк
     */
    public record Decision(Choice choice, String yaml, boolean literalText) {
        /** Сохраняет ручной ввод как самостоятельное YAML-значение. */
        public Decision(Choice choice, String yaml) {
            this(choice, yaml, false);
        }

        /** Создаёт решение, которому не нужен введённый пользователем фрагмент. */
        public Decision(Choice choice) {
            this(choice, null);
        }

        /** Запоминает текст без интерпретации его содержимого как YAML, включая пустую строку. */
        public static Decision text(String content) {
            return new Decision(Choice.CUSTOM, Objects.requireNonNull(content), true);
        }
    }

    /**
     * Содержимое правой стороны локального сравнения.
     *
     * @param text новое значение в контексте поля или элемента списка
     * @param literal фрагмент показывает внутренний текст литерала без внешнего отступа
     */
    public record Fragment(String text, boolean literal) {}

    /**
     * Вложенная группа целевого списка до и после одного решения.
     * @param before текущая строка списка со значениями выбранного контура
     * @param after та же строка с добавленным элементом
     */
    public record ListItemDiff(String before, String after) {}

    /** Фрагменты выбранной ветки до и после решения с общей цепочкой родителей от корня YAML. */
    public record ChangeDiff(String before, String after) {}

    /**
     * Результат предварительного применения выбранных действий.
     *
     * @param text полный текст целевого файла с учётом выбранного порядка
     * @param unresolved число новых веток, у которых ещё нет решения
     * @param selectedFragments фрагменты ручных значений и заглушек по путям решений
     */
    public record Preview(String text, int unresolved, Map<String, Fragment> selectedFragments) {
        /** Создаёт результат без индивидуально изменённых фрагментов. */
        public Preview(String text, int unresolved) {
            this(text, unresolved, Map.of());
        }
    }

    private final boolean editFields;
    private final String placeholder;
    private final YamlLayout target;
    private final ComparedNode root;
    private final List<ComparedNode> traversal = new ArrayList<>();
    private final Map<String, ComparedNode> decisionNodes = new HashMap<>();
    private final List<Change> changes;

    /** Разбирает оба файла с проверкой отмены и запоминает различия в порядке обхода эталона. */
    public MigrationPlan(String reference, String target, Runnable check) {
        this(reference, target, Choice.PLACEHOLDER_TEXT, check);
    }

    /**
     * Готовит перенос между двумя снимками. Уже существующие конечные значения берутся из цели.
     *
     * @param reference текст эталонного файла с переводами строк LF
     * @param target текст целевого файла с переводами строк LF
     * @param placeholder строка, которая заменяет новую ветку при выборе заглушки
     * @param check проверка отмены при разборе YAML и сопоставлении коллекций
     * @throws IllegalArgumentException при недопустимом YAML в одном из документов
     */
    public MigrationPlan(String reference, String target, String placeholder, Runnable check) {
        this(parse("Эталон", reference, check), new YamlLayout(target, parse("Цель", target, check)), false, placeholder, check);
    }

    /** Создаёт редактируемую копию для отсутствующего файла. Каждое поле по умолчанию берётся из эталона. */
    public static MigrationPlan editableCopy(String reference, Runnable check) {
        return editableCopy(reference, Choice.PLACEHOLDER_TEXT, check);
    }

    /** Создаёт редактируемую копию с той же заглушкой, что у остальных целей проекта. */
    public static MigrationPlan editableCopy(String reference, String placeholder, Runnable check) {
        YamlDocument source = parse("Эталон", reference, check);
        return new MigrationPlan(source, new YamlLayout(reference, source), true, placeholder, check);
    }

    /** Строит одно дерево сопоставления для обычной миграции или поэлементного редактирования копии. */
    private MigrationPlan(YamlDocument referenceDocument, YamlLayout target, boolean editFields, String placeholder, Runnable check) {
        this.placeholder = Objects.requireNonNull(placeholder);
        this.target = target;
        this.editFields = editFields;
        root = ComparedNode.root(referenceDocument.root, target.doc.root);
        changes = compare(check);
    }

    /** Запоминает порядок узлов для сборки цели и выделяет различия для списка решений. */
    private List<Change> compare(Runnable check) {
        YamlKeys keys = new YamlKeys();
        EmbeddedYaml embedded = new EmbeddedYaml();
        ChangeDetails details = new ChangeDetails();
        List<Change> differences = new ArrayList<>();
        Deque<ComparedNode> pending = new ArrayDeque<>(List.of(root));

        while (!pending.isEmpty()) {
            check.run();
            ComparedNode node = pending.pop();
            traversal.add(node);
            node.compare(keys, embedded, editFields, placeholder, check).reversed().forEach(pending::push);
            if (requiresDecision(node)) {
                differences.add(details.describe(node, check));
                decisionNodes.put(node.path, node);
            }
        }

        return List.copyOf(differences);
    }

    /** {@return входит ли узел в список доступных решений этого плана} */
    private boolean requiresDecision(ComparedNode node) {
        return editFields ? node.editableLeaf() : node.isAddition();
    }

    /** {@return изменится ли структура цели с учётом выбранного порядка и ещё не заполненных добавлений} */
    public boolean needsMigration(boolean reorder) {
        return !changes.isEmpty() || traversal.stream().anyMatch(node -> node.hasAutomaticChange(reorder));
    }

    /** Указывает имя стороны и координаты, по которым можно найти ошибку входного файла. */
    private static YamlDocument parse(String side, String text, Runnable check) {
        try {
            return YamlDocument.parse(text, check);
        } catch (YamlDocument.Problem error) {
            throw error.at(side);
        }
    }

    /** {@return текст заглушки, используемый при записи значений} */
    public String placeholder() {
        return placeholder;
    }

    /** {@return добавления в порядке эталона. Каждая новая ветка занимает одну строку} */
    public List<Change> changes() {
        return changes;
    }

    /** {@return доступен ли для дополнения по этому пути предпросмотр строки вложенного списка} */
    public boolean nestedListAddition(String path) {
        ComparedNode item = decisionNodes.get(path);
        return item != null && item.nestedListAddition();
    }

    /** Сравнивает только выбранную ветку. Без решения показывает добавление из эталона,
     * а при редактировании копии сравнивает исходное значение с выбранным. */
    public ChangeDiff previewChange(String path, Decision decision, boolean reorder, Runnable check) {
        check.run();
        ComparedNode node = decisionNodes.get(path);
        if (node == null) throw new IllegalArgumentException("Нет параметра для предпросмотра: " + path);
        Node value = decision == null ? node.reference : resolve(node, decision, check);
        if (node.nestedListAddition())
            return BranchPreview.compare(node.parent, node.parent.target, node.groupWithItem(value, reorder, check), check);
        return BranchPreview.compare(node, node.target, value, check);
    }

    /**
     * Показывает выбранное добавление внутри его группы. Элементы остальных групп не печатаются.
     *
     * @param path путь нового элемента в текущем плане
     * @param decision выбранное решение или {@code null} для предпросмотра эталонного значения
     * @param reorder выбрать позицию вставки относительно соседей в эталоне
     * @param check проверка отмены разбора ручного значения и печати обеих сторон
     * @return сравнение одной группы с исходными значениями именно этой цели
     */
    public ListItemDiff previewListItem(String path, Decision decision, boolean reorder, Runnable check) {
        ComparedNode item = decisionNodes.get(path);
        if (item == null || !item.nestedListAddition())
            throw new IllegalArgumentException("Нет нового элемента во вложенном списке: " + path);

        check.run();
        Node value = decision == null ? item.reference : resolve(item, decision, check);
        Node after = item.groupWithItem(value, reorder, check);
        return new ListItemDiff(ChangeDetails.fragment(item.parent, item.parent.target, check).text(),
                ChangeDetails.fragment(item.parent, after, check).text());
    }

    /**
     * Применяет решения снизу вверх. В новой копии файла исходные значения уже считаются заполненными.
     *
     * @param decisions выбор по путям текущего плана
     * @param reorder выстроить общие поля и элементы списков в порядке эталона
     * @param check проверка отмены во время сборки и печати документа
     * @return текст предпросмотра, число открытых решений и отдельные фрагменты для интерфейса
     * @throws IllegalArgumentException при неподходящем содержимом ручного решения
     */
    public Preview preview(Map<String, Decision> decisions, boolean reorder, Runnable check) {
        Map<ComparedNode, Node> values = new IdentityHashMap<>();
        Map<String, Fragment> fragments = new HashMap<>();
        int unresolved = 0;

        for (ComparedNode node : traversal.reversed()) {
            check.run();
            if (!requiresDecision(node)) {
                values.put(node, node.assemble(values, reorder, check));
                continue;
            }

            Decision decision = decisions.get(node.path);
            Node value = resolve(node, decision, check);
            if (value == null) {
                unresolved++;
                continue;
            }

            values.put(node, value);
            if (decision != null && decision.choice() != Choice.REFERENCE) {
                fragments.put(node.path, ChangeDetails.fragment(node, value, check));
            }
        }
        String text = target.replaceRoot(values.get(root), check, true);
        return new Preview(text, unresolved, Map.copyOf(fragments));
    }

    /** Реализует выбор значения. При отсутствии выбора наследует поле редактируемой копии
     * или возвращает Java null для ещё не заполненного добавления. */
    private Node resolve(ComparedNode node, Decision decision, Runnable check) {
        if (decision == null) return editFields ? node.reference : null;
        if (decision.literalText() && (decision.choice() != Choice.CUSTOM || !node.reference.isLiteralString()))
            throw new IllegalArgumentException(node.path + " · текст можно ввести только для литеральной строки");
        return switch (decision.choice()) {
            case REFERENCE -> node.reference;
            case PLACEHOLDER -> Node.string(placeholder);
            case CUSTOM -> decision.literalText() ? Node.literal(decision.yaml()) : parseCustom(node.path, decision.yaml(), check);
        };
    }

    /**
     * Принимает одно самостоятельное YAML-значение, в том числе скаляр {@code null}, список или объект.
     *
     * @param path путь параметра для диагностики ошибки
     * @param yaml текст из редактора значений
     * @param check проверка отмены во время разбора
     * @return типизированный корень введённого значения
     * @throws IllegalArgumentException для пустого ввода или ошибки синтаксиса
     */
    public static Node parseCustom(String path, String yaml, Runnable check) {
        Node value = yaml == null ? null : parse(path, yaml, check).root;
        if (value == null) throw new IllegalArgumentException(path + " · введите значение YAML, например null или \"\"");
        return value;
    }
}
