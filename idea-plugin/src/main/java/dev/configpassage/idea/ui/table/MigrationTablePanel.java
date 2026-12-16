package dev.configpassage.idea.ui.table;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.OnePixelSplitter;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;
import dev.configpassage.idea.ui.support.WindowSizeButton;
import dev.configpassage.idea.ui.table.grid.DecisionTable;
import dev.configpassage.idea.ui.table.grid.TableColors;
import dev.configpassage.idea.ui.table.grid.TableScrollPane;
import dev.configpassage.idea.ui.table.model.ComparedFile;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import dev.configpassage.idea.ui.table.model.ParameterRow;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;

import static dev.configpassage.idea.ui.support.DialogControls.row;
import static dev.configpassage.idea.ui.support.DialogControls.withSide;

/** Единая таблица файлов. Сначала показывает параметр выбранной ячейки. Предпросмотр можно свернуть. */
final class MigrationTablePanel extends JPanel {
    private final SearchTextField query = new SearchTextField(false);
    private final JBTextField search = query.getTextEditor();
    final JCheckBox pending = new JCheckBox("Только нерешённые", true);
    final WindowSizeButton sizeButton = new WindowSizeButton();
    final JCheckBox reorder = new JCheckBox("Порядок как в эталоне", true);
    final JButton reload = new JButton("Перечитать");
    private final JToggleButton fragment = new JToggleButton("Параметр"), full = new JToggleButton("Весь файл");
    private final OnePixelSplitter split = new OnePixelSplitter(true, "ConfigPropagation.Table.Preview", 0.62f);
    private final JLabel status = new JLabel(), hint = new JLabel();
    private final JProgressBar progress = new JProgressBar();
    private final DecisionTable table;
    private final TablePreview preview;

    /** Одно сравнение переиспользуется всеми файлами. В свёрнутом режиме выбор ячейки не запускает расчёты. */
    MigrationTablePanel(Project project, Disposable owner, DecisionTable table) {
        super(new BorderLayout(0, JBUI.scale(12)));
        this.table = table;
        preview = new TablePreview(project, owner);
        add(withSide(toolbar(), BorderLayout.LINE_END, sizeButton), BorderLayout.NORTH);
        fragment.setSelected(true);
        fragment.setForeground(TableColors.ACCENT);
        fragment.setEnabled(false);
        full.setEnabled(false);
        split.setFirstComponent(new TableScrollPane(table));
        add(split);
        add(footer(), BorderLayout.SOUTH);
        setPreferredSize(JBUI.size(1120, 605));
    }

    /** Поиск и фильтры слева, два взаимоисключающих переключателя сравнения справа. */
    private JPanel toolbar() {
        search.getEmptyText().setText("Файл, папка или ключ");
        search.getAccessibleContext().setAccessibleName("Поиск в таблице");
        search.getDocument().addDocumentListener(new DocumentAdapter() {
            /** Перестраивает только список видимых строк. */
            @Override protected void textChanged(DocumentEvent event) { filter(false); }
        });
        pending.addActionListener(event -> filter(true));
        JPanel filters = row(new FlowLayout(FlowLayout.LEADING, JBUI.scale(12), 0), pending, reorder);
        return withSide(withSide(query, BorderLayout.EAST, filters), BorderLayout.EAST, previewModes());
    }

    /** Пока меняется набор снимков, старые строки и фильтры не должны принимать ввод. */
    void setLoading(boolean loading) {
        reload.setVisible(false);
        pending.setEnabled(!loading);
        reorder.setEnabled(!loading);
        search.setEnabled(!loading);
        table.setEnabled(!loading);
        if (loading) message("Сравнение файлов всех контуров…", true);
    }

    /** После ошибки сканирования данные недоступны до повторного чтения. */
    void showScanError() {
        filter(false);
        reorder.setEnabled(false);
        pending.setEnabled(false);
    }

    /** Возвращает решённые строки после последнего выбора и обновляет доступность поиска. */
    void refreshFilters(boolean advance) {
        reload.setVisible(false);
        search.setEnabled(!table.sheet().isEmpty());
        boolean complete = table.sheet().progress().remaining() == 0;
        if (complete) pending.setSelected(false);
        pending.setEnabled(!complete);
        filter(advance && pending.isSelected());
    }

    /** Возвращает фокус к тому же контуру после перехода от копирования файла к заполнению полей. */
    void selectTarget(DecisionCell cell) {
        if (table.getRowCount() == 0) search.setText("");
        table.selectTarget(cell.target());
    }

    /** Фильтры не ограничивают итоговый пакет, даже когда поиск скрыл все строки. */
    private void filter(boolean advance) {
        if (!table.isEnabled()) return;
        table.filter(search.getText(), pending.isSelected(), advance);
        table.getEmptyText().setText(table.sheet().isEmpty() ? "Локальные значения сохраняются"
                : "Нет совпадений. Измените поиск или фильтр.");
    }

    /** Раскрывает скрытое фильтрами решение, если дочернее поле входит в новую ветку или в целый файл. */
    void goToParent() {
        DecisionCell cell = table.cell();
        if (cell == null || cell.ownerKey() == null) return;
        ComparedFile file = table.row().file();
        int column = MigrationTableModel.FIRST_TARGET + file.targets().indexOf(cell.target());
        if (table.goTo(file, cell.ownerKey(), column)) return;
        if (cell.governing().decision() != null) pending.setSelected(false);
        filter(false);
        if (!table.goTo(file, cell.ownerKey(), column)) {
            search.setText("");
            table.goTo(file, cell.ownerKey(), column);
        }
    }

    /** Обе кнопки могут быть отпущены одновременно, чтобы отдать всё пространство таблице. */
    private JPanel previewModes() {
        fragment.setToolTipText("Сравнить параметр от корня YAML. Нажмите ещё раз, чтобы скрыть.");
        full.setToolTipText("Сравнить текущий файл с результатом выбранных решений. Нажмите ещё раз, чтобы скрыть.");
        fragment.addActionListener(event -> toggle(full));
        full.addActionListener(event -> toggle(fragment));
        JPanel modes = row(new GridLayout(1, 2), fragment, full);
        JLabel comparison = new JLabel("Сравнить", AllIcons.Actions.Diff, JLabel.LEADING);
        comparison.setForeground(TableColors.MUTED);
        return withSide(modes, BorderLayout.WEST, comparison);
    }

    /** Повторный щелчок скрывает редактор. Смена строки не меняет выбранный режим. */
    private void toggle(JToggleButton other) {
        other.setSelected(false);
        fragment.setForeground(fragment.isSelected() ? TableColors.ACCENT : null);
        full.setForeground(full.isSelected() ? TableColors.ACCENT : null);
        selection();
        if (table.cell() != null) SwingUtilities.invokeLater(() -> {
            if (table.isShowing() && table.cell() != null)
                table.scrollRectToVisible(table.getCellRect(table.getSelectedRow(), table.getSelectedColumn(), true));
        });
    }

    /** Показывает общий прогресс, а при ошибке освобождает место для причины и кнопки перечитывания. */
    private JPanel footer() {
        status.getAccessibleContext().setAccessibleName("Состояние таблицы");
        status.putClientProperty("html.disable", true);
        hint.putClientProperty("html.disable", true);
        hint.setForeground(TableColors.MUTED);
        progress.setPreferredSize(JBUI.size(96, 5));
        reload.setVisible(false);
        JPanel counts = withSide(status, BorderLayout.WEST, progress);
        counts.add(withSide(hint, BorderLayout.EAST, reload), BorderLayout.EAST);
        return counts;
    }

    /** Статус загрузки и диагностика остаются доступны даже при пустом результате поиска. */
    void message(String text, boolean busy) {
        status.setText(text);
        status.setToolTipText(text);
        hint.setVisible(false);
        progress.setIndeterminate(busy);
        progress.setVisible(busy);
    }

    /** Показывает фактическое число ручных решений. Автоматические изменения не увеличивают счётчик. */
    void summary(MigrationTableModel.Progress progressState) {
        int done = progressState.total() - progressState.remaining();
        String counts = progressState.total() == 0 ? "" : "Решено " + done + " из " + progressState.total() + "    ·    ";
        counts += "Файлов: " + progressState.files();
        if (progressState.automatic() > 0) counts += "    ·    С автоизменениями: " + progressState.automatic();
        message(counts, false);
        progress.setMaximum(progressState.total());
        progress.setValue(done);
        progress.setVisible(progressState.total() > 0);
        hint.setVisible(true);
        hint();
    }

    /** После частичной записи напоминает, что открытые вопросы появятся при следующем сравнении. */
    void finished(int remaining) {
        reorder.setEnabled(false);
        message(remaining == 0 ? "Миграция завершена" : "Изменения применены частично. Осталось решений: " + remaining, false);
        table.getEmptyText().setText(remaining == 0 ? "Изменения применены. Для отмены используйте Undo в IDEA."
                : "Чтобы продолжить, запустите миграцию снова.");
    }

    /** Даёт подсказку только о доступных командах выбранной ячейки. */
    private void hint() {
        DecisionCell cell = table.cell();
        if (cell == null) hint.setText("");
        else if (cell.ownerKey() != null) hint.setText("Enter — перейти к решению родительской ветки");
        else if (cell.removal()) hint.setText("Enter — оставить или удалить      Tab — дальше");
        else if (cell.existing() != null) hint.setText(cell.decision() == null
                ? "Enter — изменить с подтверждением" : "Enter — изменить      Delete — вернуть исходное");
        else if (cell.change() == null) {
            if (!table.row().automatic()) hint.setText("Только чтение");
            else hint.setText(cell.value().isEmpty() ? "Нет изменений в этом контуре" : "Изменится автоматически");
        } else hint.setText("Пробел — взять из эталона      Enter — ввести своё      Tab — дальше");
    }

    /** В режиме фрагмента показывает именно выбранную ветку, включая решение по её родителю. */
    void selection() {
        hint();
        ParameterRow row = table.row();
        DecisionCell cell = table.cell();
        fragment.setEnabled(cell != null);
        full.setEnabled(cell != null);
        if (row != null && row.file().review() == null) message(row.file().path() + " · " + row.file().error(), false);
        if (cell == null || !fragment.isSelected() && !full.isSelected()) {
            if (split.getSecondComponent() != null) {
                split.setSecondComponent(null);
                preview.clear();
            }
            return;
        }
        if (split.getSecondComponent() == null) split.setSecondComponent(preview.editor());
        preview.show(row, cell, fragment.isSelected(), reorder.isSelected());
    }
}
