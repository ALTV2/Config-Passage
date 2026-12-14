package dev.configpassage.idea.ui.migration;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.ui.OnePixelSplitter;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.idea.migration.ComparedPair;
import dev.configpassage.idea.ui.decisions.DecisionPanel;
import dev.configpassage.idea.ui.decisions.FileDecisions;
import dev.configpassage.idea.ui.support.LatestTask;
import java.awt.BorderLayout;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToggleButton;

import static dev.configpassage.idea.ui.support.DialogControls.heading;
import static dev.configpassage.idea.ui.support.DialogControls.withSide;

/** Независимые решения и предпросмотр одного целевого контура для открытого файла. */
final class TargetPanel extends JPanel {
    /**
     * Черновик одной цели. Совпадение обеих версий гарантирует, что сохранённые пути относятся к тем же данным.
     * @param referenceStamp версия документа эталона на момент сравнения
     * @param targetStamp версия цели или −1 при создании файла
     * @param fields выбран ли поэлементный режим создания файла
     * @param fullPreview открыт ли предпросмотр всего файла
     * @param active решения текущего режима
     * @param other решения второго режима, восстановимые при переключении
     */
    record Draft(long referenceStamp, long targetStamp, boolean fields, boolean fullPreview,
                 Map<String, Decision> active, Map<String, Decision> other) {
        /** {@return можно ли отбросить пустой черновик обычной миграции} */
        boolean empty() {
            return !fields && !fullPreview && active.isEmpty() && other.isEmpty();
        }
    }

    private final ComparedPair pair;
    private final Runnable updated;
    private final BooleanSupplier reorder;
    private final LatestTask calculation;
    private final PlanView diff;
    private final DecisionPanel choices;
    private final JLabel heading = heading("Новые параметры");
    private final JToggleButton fields = new JToggleButton("Выбрать по полям");
    private Map<String, Decision> otherMode = Map.of();
    private ComparedPair.Result result;
    private String error = "";

    /**
     * Готовит вкладку одной цели. Метод {@link #open} запускает первый расчёт после подключения соседних вкладок.
     * @param project проект для создания редакторов и фоновых задач
     * @param lifetime владелец ресурсов текущего файла, освобождаемый при смене пути
     * @param pair снимки документов и план переноса в этот контур
     * @param reorder поставщик текущего режима упорядочивания
     * @param updated уведомляет об изменении готовности общей записи
     * @param group решения по общим путям или null для единственной цели
     */
    TargetPanel(Project project, Disposable lifetime, ComparedPair pair, BooleanSupplier reorder,
                Runnable updated, FileDecisions group) {
        super(new BorderLayout());
        this.pair = pair;
        this.updated = updated;
        this.reorder = reorder;
        calculation = new LatestTask(project, lifetime);
        diff = new PlanView(project, lifetime, pair.reference().file().getFileType());
        choices = new DecisionPanel(project, this::preview, this::showDiff, group, pair.plan().placeholder());
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        add(splitPane());
    }

    /** Разделяет список решений и предпросмотр подвижной границей, положение которой запоминает IDEA. */
    private JComponent splitPane() {
        JPanel values = withSide(choices, BorderLayout.NORTH, sourceHeader());
        JPanel preview = diff.component(() -> {
            showDiff(choices.selected());
            choices.focusSelection();
        }, () -> showDiff(null));
        OnePixelSplitter split = new OnePixelSplitter(false, "ConfigPassage.Migration.ParametersWidth", 0.34f);
        values.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
        preview.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 0));
        split.setFirstComponent(values);
        split.setSecondComponent(preview);
        return split;
    }

    /** Предлагает режим редактирования по полям только при создании структурированного файла. */
    private JPanel sourceHeader() {
        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.add(heading);
        if (pair.fields() != null && pair.fields().changes().stream().anyMatch(c -> !c.path().equals("$"))) {
            fields.setToolTipText("Заполнить новый файл из эталона и изменить отдельные поля");
            fields.addActionListener(event -> switchMode());
            header.add(fields, BorderLayout.EAST);
        }
        return header;
    }

    /** Возвращает клавиатуру к списку при явном переходе на этот контур. */
    void focusChoices() {
        choices.focusSelection();
    }

    /** Восстанавливает решения только для той же версии эталона и цели. */
    void open(Draft saved) {
        if (saved != null && saved.referenceStamp() == pair.reference().stamp() && saved.targetStamp() == targetStamp()) {
            fields.setSelected(saved.fields());
            otherMode = saved.other();
            reset(saved.active());
            if (saved.fullPreview()) showDiff(null);
        } else {
            reset(Map.of());
        }
    }

    /** При переключении оба способа создания сохраняют независимые решения до записи. */
    private void switchMode() {
        Map<String, Decision> next = otherMode;
        otherMode = choices.decisions();
        reset(next);
    }

    /** Обновляет список полей или список добавлений и строит его предпросмотр. */
    private void reset(Map<String, Decision> saved) {
        result = null;
        boolean editing = fields.isSelected();
        heading.setText(editing ? "Поля нового файла" : pair.target() == null ? "Новый файл" : "Новые параметры");
        choices.reset((editing ? pair.fields() : pair.plan()).changes(), saved, editing);
        preview();
    }

    /** {@return версия целевого документа или −1, если файл ещё предстоит создать} */
    private long targetStamp() {
        return pair.target() == null ? -1 : pair.target().stamp();
    }

    /** {@return черновик для возврата к этому файлу} */
    Draft draft() {
        return new Draft(pair.reference().stamp(), targetStamp(), fields.isSelected(), diff.fullFile(),
                choices.decisions(), otherMode);
    }

    /** Пересчитывает только активный набор решений этой вкладки, исключая применение устаревшего результата. */
    void preview() {
        result = null;
        error = "";
        refreshPreview();

        Map<String, Decision> decisions = choices.decisions();
        boolean ordered = reorder.getAsBoolean();
        boolean byField = fields.isSelected();
        calculation.start(check -> pair.preview(byField, decisions, ordered, check), ready -> {
            result = ready;
            error = ready.issue();
            if (diff.fullFile()) showDiff(null);
            updated.run();
        }, failure -> {
            error = Objects.toString(failure.getMessage(), "Не удалось рассчитать результат");
            diff.message(error);
            updated.run();
        });
    }

    /** Обновляет открытый режим сравнения и уведомляет окно об изменении готовности вкладки. */
    private void refreshPreview() {
        showDiff(diff.fullFile() ? null : choices.selected());
        updated.run();
    }

    /** Переключает diff на выбранное добавление или весь файл. До готовности результата показывает ожидание. */
    private void showDiff(Change change) {
        diff.selectMode(change == null ? null : change.referencePath(), choices.selected() != null);

        if (change != null) {
            showChange(change);
        } else if (result != null && pair.target() == null && result.preview().skipped()) {
            diff.message("Создание файла пропущено");
        } else if (result != null) {
            String original = pair.target() == null ? "" : pair.target().text();
            diff.showResult(original, result.preview().text());
        } else {
            diff.message(error.isEmpty() ? "Подготовка предпросмотра…" : error);
        }
    }

    /** Сравнивает выбранную ветку отдельно от расчёта всего файла, в том числе при ручном вводе и смене порядка. */
    private void showChange(Change change) {
        boolean copy = fields.isSelected();
        MigrationPlan plan = copy ? pair.fields() : pair.plan();
        Decision decision = choices.decision(change);
        boolean ordered = reorder.getAsBoolean();
        String before = copy ? "Копия эталона" : "Текущая цель";
        diff.showParameter(plan, change, decision, ordered, before);
    }

    /** {@return есть ли ошибка или открытые решения, к которым можно перейти с готовой вкладки} */
    boolean needsAttention() {
        return !error.isEmpty() || result != null && result.preview().unresolved() > 0;
    }

    /** {@return готов ли актуальный результат к общей записи или переходу без изменений} */
    boolean ready() {
        return result != null && error.isEmpty() && result.preview().unresolved() == 0;
    }

    /** {@return последний предпросмотр, использованный для общей команды записи} */
    ComparedPair.Result result() {
        return result;
    }

    /** {@return короткое состояние контура для подписи вкладки} */
    String status() {
        if (!error.isEmpty()) return "Ошибка";
        if (result == null) return "…";
        int remaining = result.preview().unresolved();
        if (remaining != 0) return "Без решения: " + remaining;
        if (pair.target() == null) return result.changed() ? "Новый файл" : "Пропущено";
        return result.changed() ? "Готово" : "Без изменений";
    }

    /** {@return причина блокировки записи, если она есть} */
    String error() {
        return error;
    }
}
