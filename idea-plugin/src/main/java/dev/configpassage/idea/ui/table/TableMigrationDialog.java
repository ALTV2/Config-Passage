package dev.configpassage.idea.ui.table;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.DocumentAdapter;
import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.idea.migration.FileReview;
import dev.configpassage.idea.settings.EnvironmentSettings;
import dev.configpassage.idea.ui.decisions.ValueDialog;
import dev.configpassage.idea.ui.support.DialogControls;
import dev.configpassage.idea.ui.support.LatestTask;
import dev.configpassage.idea.ui.table.grid.CellMenu;
import dev.configpassage.idea.ui.table.grid.DecisionTable;
import dev.configpassage.idea.ui.table.model.ComparedFile;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import dev.configpassage.idea.ui.table.model.PreparedBatch;
import java.util.List;
import java.util.Objects;
import javax.swing.JComponent;
import javax.swing.event.DocumentEvent;

/** Альтернативный режим. Вся миграция остаётся черновиком до подтверждения единой команды записи. */
public final class TableMigrationDialog extends DialogWrapper {
    private final Project project;
    private final EnvironmentConfig config;
    private final AdditionMode additions;
    private final String reference;
    private final List<String> targets;
    private final LatestTask loader;
    private final MigrationTableModel model;
    private final DecisionTable table;
    private final MigrationTablePanel view;
    private List<ComparedFile> files = List.of();
    private PreparedBatch ready;
    private boolean loading;

    /**
     * Создаёт таблицу для одного направления переноса. Снимки файлов читает после открытия окна,
     * чтобы фоновое чтение учитывало модальность диалога IDEA.
     *
     * @param project проект для редакторов, команды записи и общей отмены
     * @param config проверенные корни контуров, исключения и текст заглушки
     * @param reference имя исходного контура
     * @param targets имена целевых контуров в порядке столбцов
     */
    public TableMigrationDialog(Project project, EnvironmentConfig config, String reference, List<String> targets) {
        super(project);
        this.project = project;
        this.config = config;
        boolean split = project.getService(EnvironmentSettings.class).splitNewKeys();
        additions = split ? AdditionMode.KEYS : AdditionMode.BLOCKS;
        this.reference = reference;
        this.targets = List.copyOf(targets);
        loader = new LatestTask(project, getDisposable());
        model = new MigrationTableModel(reference, targets, this::choose);
        CellMenu menu = new CellMenu(this::decide, this::reset, this::switchFields, this::goToParent);
        table = new DecisionTable(model, this::selection, menu, this::invalid);
        view = new MigrationTablePanel(project, getDisposable(), table);
        setTitle("Config Propagation · таблица");
        setOKButtonText("Применить всё");
        setCancelButtonText("Закрыть");
        init();
        view.sizeButton.preferTitleBar(this);
        bindActions();
        busy(true);
    }

    /** Переключение фильтров не перечитывает диск и не затрагивает решения по скрытым файлам. */
    private void bindActions() {
        view.search.getDocument().addDocumentListener(new DocumentAdapter() {
            /** Перестраивает только список видимых строк. */
            @Override protected void textChanged(DocumentEvent event) { filter(false); }
        });
        view.pending.addActionListener(event -> filter(true));
        view.reorder.addActionListener(event -> rebuild());
        view.reload.addActionListener(event -> scan());
        table.addPropertyChangeListener("tableCellEditor", event -> {
            if (table.isEditing()) setOKActionEnabled(false);
            else if (!loading && !view.reload.isVisible()) updateStatus();
        });
        DialogControls.onOpen(getWindow(), this::scan);
    }

    /** {@return таблица, инструменты выбора и встроенный diff} */
    @Override protected JComponent createCenterPanel() { return view; }

    /** Размеры таблицы и классического окна хранятся независимо. */
    @Override protected String getDimensionServiceKey() { return "ConfigPropagation.Table"; }

    /** После открытия клавиши управления таблицей доступны без лишнего щелчка. */
    @Override public JComponent getPreferredFocusedComponent() { return table; }

    /** Блокирует действия до получения согласованного снимка всех сервисов. */
    private void busy(boolean value) {
        loading = value;
        view.reload.setVisible(false);
        view.pending.setEnabled(!value);
        view.reorder.setEnabled(!value);
        view.search.setEnabled(!value);
        table.setEnabled(!value);
        if (value) {
            view.message("Сравнение файлов всех контуров…", true);
            setOKActionEnabled(false);
            ready = null;
        }
    }

    /** При повторном чтении переносит только решения для неизменившихся пар документов. */
    private void scan() {
        busy(true);
        loader.start(check -> ComparedFile.scan(config, reference, targets, additions, check), loaded -> {
            files = ComparedFile.restore(files, loaded);
            busy(false);
            rebuild();
            table.requestFocusInWindow();
        }, failure -> {
            // До успешного перечитывания сохраняем предыдущие черновики, но исключаем их из записи.
            busy(false);
            model.rebuild(List.of(), false);
            filter(false);
            view.reorder.setEnabled(false);
            view.pending.setEnabled(false);
            failed(failure);
        });
    }

    /** При создании нового файла можно заполнить его целиком или переопределить значения отдельных полей. */
    private void switchFields() {
        DecisionCell cell = table.cell();
        if (cell == null || !cell.target().canExpand()) return;
        cell.target().toggleMode();
        view.pending.setSelected(false);
        rebuild();
        if (model.getRowCount() == 0) view.search.setText("");
        table.selectTarget(cell.target());
    }

    /** Оставляет на экране только применимые файлы, не теряя черновики при изменении порядка. */
    private void rebuild() {
        model.rebuild(files, view.reorder.isSelected());
        view.search.setEnabled(!model.isEmpty());
        refresh(false);
    }

    /** Обновляет подсказку и открытое сравнение, когда загружены все строки. */
    private void selection() {
        if (!loading) view.selection();
    }

    /** Раскрывает скрытое фильтрами решение, если дочернее поле входит в новую ветку или в целый файл. */
    private void goToParent() {
        DecisionCell cell = table.cell();
        if (cell == null || cell.ownerKey() == null) return;
        ComparedFile file = table.row().file();
        int column = MigrationTableModel.FIRST_TARGET + file.targets().indexOf(cell.target());
        if (table.goTo(file, cell.ownerKey(), column)) return;
        if (cell.governing().decision() != null) view.pending.setSelected(false);
        filter(false);
        if (!table.goTo(file, cell.ownerKey(), column)) {
            view.search.setText("");
            table.goTo(file, cell.ownerKey(), column);
        }
    }

    /** Запрашивает ручной ввод один раз. Общая команда пропускает уже заполненные и существующие ячейки. */
    private void decide(Choice choice, boolean shared) {
        DecisionCell cell = table.cell();
        if (loading || cell == null) return;
        if (cell.existing() != null && !shared && choice == Choice.CUSTOM
                && table.getSelectedColumn() >= MigrationTableModel.FIRST_TARGET) {
            ExistingValueDialog.edit(project, table.row(), cell).ifPresent(value -> choose(cell, value));
            return;
        }
        if (cell.change() == null || shared && table.row().pending() == 0) return;

        ValueDialog.choose(project, cell.change(), choice, cell.decision(), shared)
                .ifPresent(value -> applyChoice(cell, value, shared));
    }

    /** Обновляет таблицу только после заполнения всех подходящих ячеек выбранной строки. */
    private void applyChoice(DecisionCell cell, Decision value, boolean shared) {
        if (!shared) {
            choose(cell, value);
            return;
        }
        for (DecisionCell target : table.row().cells()) {
            if (target.pending()) model.choose(target, value);
        }
        refresh(true);
    }

    /** Отменяет выбор только в активной ячейке. */
    private void reset() {
        DecisionCell cell = table.cell();
        if (cell != null && cell.decision() != null) choose(cell, null);
    }

    /** Ввод из редактора ячейки проходит тот же путь, что и решение из меню. */
    private void choose(DecisionCell cell, Decision decision) {
        model.choose(cell, decision);
        if (cell.existing() == null) refresh(decision != null);
        else rebuild();
    }

    /** Сразу убирает решённые строки. После последнего выбора открывает всю таблицу для проверки. */
    private void refresh(boolean advance) {
        loader.cancel();
        ready = null;
        setOKActionEnabled(false);
        view.reload.setVisible(false);
        boolean complete = model.progress().remaining() == 0;
        if (complete) view.pending.setSelected(false);
        view.pending.setEnabled(!complete);
        filter(advance && view.pending.isSelected());
        updateStatus();
        if (model.isEmpty() || !complete || model.firstError() != null) return;

        loader.start(PreparedBatch.snapshot(model.activeFiles(), view.reorder.isSelected()), batch -> {
            ready = batch;
            updateStatus();
        }, this::failed);
    }

    /** Фильтры не ограничивают итоговый пакет, даже когда поиск скрыл все строки. */
    private void filter(boolean advance) {
        if (loading) return;
        table.filter(view.search.getText(), view.pending.isSelected(), advance);
        table.getEmptyText().setText(model.isEmpty() ? "Локальные значения сохраняются"
                : "Нет совпадений. Измените поиск или фильтр.");
    }

    /** Показывает общий прогресс, включая скрытые строки и автоматические изменения. */
    private void updateStatus() {
        setOKActionEnabled(false);
        ComparedFile error = model.firstError();
        if (error != null) {
            invalid(error.path() + " · " + error.error());
            view.reload.setVisible(true);
            return;
        }
        if (model.isEmpty()) {
            view.message("Все контуры актуальны", false);
            return;
        }
        boolean preparing = model.progress().remaining() == 0 && ready == null;
        if (preparing) view.message("Проверка перед записью…", true);
        else if (ready != null && ready.operations().isEmpty()) view.message("Нет изменений для записи", false);
        else view.summary(model.progress());
        setOKActionEnabled(ready != null && !ready.operations().isEmpty() && !table.isEditing());
    }

    /** Сообщает ошибку, сохраняя введённые решения для исправления на месте. */
    private void invalid(String reason) {
        view.message(reason, false);
        setOKActionEnabled(false);
    }

    /** После внешних изменений можно обновить снимки без повторного запуска всего диалога. */
    private void failed(Throwable failure) {
        ready = null;
        invalid(Objects.toString(failure.getMessage(), "Не удалось подготовить миграцию"));
        view.reload.setVisible(true);
    }

    /** Случайное закрытие окна не должно уничтожать решения по нескольким сервисам. */
    @Override public void doCancelAction() {
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
            return;
        }
        boolean dirty = (ready == null || !ready.operations().isEmpty()) && files.stream().anyMatch(ComparedFile::hasDraft);
        if (!dirty || Messages.showOkCancelDialog(view, "Введённые значения и выбранные решения будут потеряны.",
                "Закрыть таблицу?", "Закрыть без записи", "Вернуться к таблице", Messages.getQuestionIcon()) == Messages.OK)
            super.doCancelAction();
    }

    /** Применяет именно подтверждённый пакет, не зависящий от строки выбора и текущего фильтра. */
    @Override protected void doOKAction() {
        if (ready == null || !isOKActionEnabled() || table.isEditing()) return;
        if (!new ApplyTableDialog(project, ready.operations()).showAndGet()) return;
        try {
            FileReview.applyAll(project, ready.results());
            files = List.of();
            rebuild();
            view.message("Миграция завершена", false);
            getButton(getOKAction()).setVisible(false);
            view.reorder.setEnabled(false);
            table.getEmptyText().setText("Изменения применены. Для отмены используйте Undo в IDEA.");
        } catch (RuntimeException error) {
            failed(error);
        }
    }
}
