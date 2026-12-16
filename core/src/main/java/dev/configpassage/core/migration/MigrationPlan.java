package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.ArrayRemoval;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static dev.configpassage.core.yaml.YamlDocument.parse;

/**
 * План переноса одного относительного файла в один контур. При создании сопоставляет узлы эталона
 * и цели, в том числе содержимое подходящих строковых литералов. Многократный вызов
 * {@link #preview} применяет текущий выбор к этому же сравнению и не записывает файл на диск.
 */
public final class MigrationPlan {
    /** Название исходной стороны до привязки ошибки YAML к конкретному контуру. */
    public static final String REFERENCE_LABEL = "Эталон";

    /**
     * Добавление, запрос удаления элемента списка или редактируемое поле новой копии.
     *
     * @param path путь решения с исходными индексами цели
     * @param referencePath общий адрес строки, для удаления включает служебный индекс цели
     * @param displayPath путь с подписями объектов для списка в интерфейсе
     * @param reference YAML эталона или Java null при отсутствии элемента
     * @param referenceSnippet фрагмент эталона или текущее значение удаляемого элемента
     * @param literalText следует ли трактовать ручной ввод как текст внутри литерала
     */
    public record Change(String path, String referencePath, String displayPath, String reference,
                         String referenceSnippet, boolean literalText) {
        /** {@return отсутствует ли этот элемент списка в эталоне} */
        public boolean removal() {
            return reference == null;
        }

        /** {@return содержимое литерала без внешнего отступа или самостоятельное значение YAML} */
        public String valueText() {
            return removal() || literalText ? referenceSnippet : reference;
        }

        /** При повторном вводе восстанавливает ручную правку. Для остальных решений предлагает эталон. */
        public String initialText(Decision previous) {
            return previous != null && previous.choice() == Choice.CUSTOM ? previous.yaml() : valueText();
        }
    }

    /**
     * Решение для одного пути и одного контура.
     *
     * @param choice выбор для нового значения или элемента, отсутствующего в эталоне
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
     * @param text полный текст целевого файла с учётом выбранного порядка
     * @param unresolved число нерешённых добавлений и удалений из списков
     * @param selectedFragments фрагменты ручных значений и заглушек по путям решений
     * @param skipped в новый файл пока нечего записывать, в том числе при частичной миграции
     */
    public record Preview(String text, int unresolved, Map<String, Fragment> selectedFragments, boolean skipped) {
        /** Создаёт результат без индивидуально изменённых фрагментов. */
        public Preview(String text, int unresolved) { this(text, unresolved, Map.of()); }

        /** Сохраняет обычный результат, включая намеренное создание пустого файла. */
        public Preview(String text, int unresolved, Map<String, Fragment> fragments) { this(text, unresolved, fragments, false); }
    }

    private final String placeholder;
    private final YamlLayout target;
    private final ExistingValues existing;
    private final PlanIndex index;

    /** Разбирает оба файла с проверкой отмены и запоминает различия в порядке обхода эталона. */
    public MigrationPlan(String reference, String target, Runnable check) {
        this(reference, target, Choice.PLACEHOLDER_TEXT, check);
    }

    /** При обычном переносе одно решение относится ко всей отсутствующей ветке. */
    public MigrationPlan(String reference, String target, String placeholder, Runnable check) {
        this(reference, target, placeholder, AdditionMode.BLOCKS, check);
    }

    /** По умолчанию каждый элемент, оставшийся только в массиве цели, требует отдельного решения. */
    public MigrationPlan(String reference, String target, String placeholder, AdditionMode mode, Runnable check) {
        this(reference, target, placeholder, mode, ArrayRemoval.CONFIRM, check);
    }

    /**
     * Сопоставляет документы один раз. Для отсутствующего файла сохраняет оформление эталона,
     * но в режиме отдельных ключей оставляет каждое значение до явного выбора пользователя.
     * @param reference исходный YAML эталона с переводами строк LF
     * @param target содержимое цели, пустая строка для пустого файла или null для новой копии
     * @param placeholder текст заглушки проекта
     * @param mode режим выбора новых значений
     * @param arrayRemoval как поступить с элементами существующих массивов, которых нет в эталоне
     * @param check проверка отмены при разборе и сопоставлении коллекций
     */
    public MigrationPlan(String reference, String target, String placeholder, AdditionMode mode,
                         ArrayRemoval arrayRemoval, Runnable check) {
        this.placeholder = Objects.requireNonNull(placeholder);
        YamlDocument source = parse(REFERENCE_LABEL, reference, check);
        this.target = target == null ? new YamlLayout(reference, source) : new YamlLayout(target, parse("Цель", target, check));
        Node current = target == null && mode != AdditionMode.COPY ? null : this.target.root();
        existing = new ExistingValues(Set.of());
        index = new PlanIndex(ComparedNode.root(source.root, current), mode, arrayRemoval, placeholder, existing, check);
    }

    /** Создаёт редактируемую копию для отсутствующего файла с обычной заглушкой. */
    public static MigrationPlan editableCopy(String reference, Runnable check) {
        return editableCopy(reference, Choice.PLACEHOLDER_TEXT, check);
    }

    /** Создаёт редактируемую копию с той же заглушкой, что у остальных целей проекта. */
    public static MigrationPlan editableCopy(String reference, String placeholder, Runnable check) {
        return new MigrationPlan(reference, null, placeholder, AdditionMode.COPY, check);
    }

    /** {@return берёт ли незаполненное поле значение эталона без явного решения} */
    public boolean inheritsReference() {
        return index.inheritsReference();
    }

    /** {@return есть ли ручные решения или автоматические изменения при выбранном порядке} */
    public boolean needsMigration(boolean reorder) {
        return !index.changes().isEmpty() || hasAutomaticChanges(reorder);
    }

    /** {@return изменятся ли ключи, порядок или отступы без ручного выбора} */
    public boolean hasAutomaticChanges(boolean reorder) {
        return index.hasAutomaticChanges(reorder);
    }

    /**
     * Возвращает координаты узла от корня эталона. Лексикографическое сравнение массивов восстанавливает
     * общий порядок строк, даже если на разных контурах отсутствуют разные ветки.
     *
     * @param change изменение из текущего плана
     * @return новый массив индексов, пустой для корневого узла
     * @throws IllegalArgumentException если путь не входит в план
     */
    public int[] referencePosition(Change change) {
        ComparedNode node = index.decision(change.path());
        if (node == null) throw new IllegalArgumentException("Нет решения по пути " + change.path());
        return node.referencePosition();
    }

    /**
     * Создаёт представление для строк общей таблицы. Использует уже разобранные документы, не меняя обычный план.
     * @param paths пути добавлений из всех выбранных контуров в координатах эталона
     * @param check проверка отмены для больших списков и встроенных документов
     * @return план с доступом только к существующим значениям перечисленных строк
     */
    public MigrationPlan forTable(Set<String> paths, Runnable check) {
        return paths.isEmpty() || inheritsReference() || index.root().target == null ? this : new MigrationPlan(this, paths, check);
    }

    /** Сопоставляет и одинаковые литералы, если в другом контуре внутри них есть добавления. */
    private MigrationPlan(MigrationPlan original, Set<String> paths, Runnable check) {
        placeholder = original.placeholder;
        target = original.target;
        existing = new ExistingValues(paths);
        index = original.index.forTable(existing, placeholder, check);
    }

    /** {@return значение существующей ячейки по пути эталона или null, если соответствия нет} */
    public ExistingValue existing(String referencePath) {
        return existing.get(referencePath);
    }

    /** {@return краткие подписи только существующих значений, включая YAML-null и вложенные документы} */
    public Map<String, String> existingValues(Set<String> paths, Runnable check) {
        return forTable(paths, check).existing.summaries();
    }

    /** {@return текст заглушки, используемый при записи значений} */
    public String placeholder() {
        return placeholder;
    }

    /** {@return ручные решения, включая неподтверждённые удаления из списков} */
    public List<Change> changes() {
        return index.changes();
    }

    /** {@return доступен ли для дополнения по этому пути предпросмотр строки вложенного списка} */
    public boolean nestedListAddition(String path) {
        ComparedNode item = index.decision(path);
        return item != null && item.nestedListAddition();
    }

    /** Сравнивает выбранную ветку. До выбора показывает возможное добавление или удаление.
     * В отличие от локального сравнения, полная запись сохраняет неподтверждённые элементы. */
    public ChangeDiff previewChange(String path, Decision decision, boolean reorder, Runnable check) {
        check.run();
        ComparedNode node = index.decision(path);
        if (node == null) throw new IllegalArgumentException("Нет параметра для предпросмотра: " + path);
        Node value = previewValue(node, decision, check);
        if (node.nestedListAddition() || node.isRemoval() && node.parent.isListItem()) {
            Node group = BranchPreview.groupWithItem(node, value, reorder, check);
            return BranchPreview.compare(node.parent, node.parent.target, group, check);
        }
        return BranchPreview.compare(node, node.target, value, check);
    }

    /** Показывает исходную и дополненную группу без соседних групп. При отсутствии решения
     * вставляет значение эталона с учётом выбранного порядка. */
    public ListItemDiff previewListItem(String path, Decision decision, boolean reorder, Runnable check) {
        ComparedNode item = index.decision(path);
        if (item == null || !item.nestedListAddition())
            throw new IllegalArgumentException("Нет нового элемента во вложенном списке: " + path);

        check.run();
        Node value = previewValue(item, decision, check);
        Node after = BranchPreview.groupWithItem(item, value, reorder, check);
        return new ListItemDiff(ChangeDetails.fragment(item.parent, item.parent.target, check).text(),
                ChangeDetails.fragment(item.parent, after, check).text());
    }

    /** Собирает результат обычной миграции без разрешения заменять существующие значения. */
    public Preview preview(Map<String, Decision> decisions, boolean reorder, Runnable check) {
        return preview(decisions, Map.of(), reorder, check);
    }

    /**
     * Применяет решения и отдельно подтверждённые правки видимых ячеек. Ключи замен относятся к эталону.
     * Отсутствие замены всегда сохраняет исходное значение цели.
     */
    public Preview preview(Map<String, Decision> decisions, Map<String, Decision> edits, boolean reorder, Runnable check) {
        PreviewAssembler result = new PreviewAssembler(reorder, placeholder, check);
        Map<String, Node> replacements = result.replacements(existing, edits);
        for (ComparedNode node : index.activeNodes(replacements.keySet(), check)) {
            check.run();
            if (index.requiresDecision(node)) {
                Decision decision = decisions.get(node.path);
                result.addDecision(node, decision, inheritsReference());
            } else {
                result.assemble(node, replacements.get(node.path), inheritsReference());
            }
        }
        return result.finish(index.root(), target);
    }

    /** Локальный diff до первого выбора показывает эталон. В полную запись невыбранное значение ещё не попадает. */
    private Node previewValue(ComparedNode node, Decision decision, Runnable check) {
        return decision == null ? node.reference : PreviewAssembler.resolve(node, decision, placeholder, check);
    }

    /** Разбирает одно самостоятельное YAML-значение, включая скаляр null, список или объект.
     * При пустом вводе или синтаксической ошибке сообщает путь редактируемого параметра. */
    public static Node parseCustom(String path, String yaml, Runnable check) {
        Node value = yaml == null ? null : parse(path, yaml, check).root;
        if (value == null) throw new IllegalArgumentException(path + " · введите значение YAML, например null или \"\"");
        return value;
    }
}
