package dev.configpassage.idea.ui.table.grid;

import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import dev.configpassage.idea.ui.table.model.ComparedFile;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import dev.configpassage.idea.ui.table.model.ParameterRow;
import dev.configpassage.idea.ui.table.model.TargetDecisions;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.event.MouseEvent;
import java.util.EventObject;
import java.util.function.Consumer;
import javax.swing.ListSelectionModel;
import javax.swing.event.ChangeEvent;
import javax.swing.table.TableColumn;

/** Навигация по целям и быстрый ввод простых значений. Модель оперирует индексами видимых строк. */
public final class DecisionTable extends JBTable {
    private final MigrationTableModel sheet;
    private final Runnable selection;
    private final TableInput input;
    private boolean refreshing;

    /**
     * Настраивает таблицу с одиночным выбором и вводом YAML непосредственно в ячейке.
     *
     * @param sheet общая модель основной и закреплённой областей таблицы
     * @param selection обновляет подсказку и открытый предпросмотр после смены строки или цели
     * @param menu действия для текущего параметра и его родительской ветки
     * @param error показывает ошибку разбора без потери введённого значения
     */
    public DecisionTable(MigrationTableModel sheet, Runnable selection, CellMenu menu, Consumer<String> error) {
        super(sheet);
        this.sheet = sheet;
        this.selection = selection;
        configure(error);
        input = new TableInput(this, menu);
        getSelectionModel().addListSelectionListener(event -> changed(event.getValueIsAdjusting()));
        getColumnModel().getSelectionModel().addListSelectionListener(event -> changed(event.getValueIsAdjusting()));
    }

    /** Оставляет стабильные индексы контуров при изменении размеров и прокрутке таблицы. */
    private void configure(Consumer<String> error) {
        getAccessibleContext().setAccessibleName("Таблица миграции");
        configureColumns(this, sheet);
        setRowHeight(Math.max(JBUI.scale(43), getFontMetrics(getFont()).getHeight() * 2 + JBUI.scale(7)));
        setDefaultEditor(Object.class, new InlineEditor(error));
        putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        columnWidths();
    }

    /** Одинаково оформляет прокручиваемую часть таблицы и закреплённые колонки. */
    static void configureColumns(JBTable table, MigrationTableModel sheet) {
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setDefaultRenderer(new ColumnHeader(sheet));
        table.setCellSelectionEnabled(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setShowGrid(false);
        table.setIntercellSpacing(JBUI.size(0, 0));
        table.setDefaultRenderer(Object.class, new DecisionCellRenderer());
    }

    /** {@return модель с координатами строк после применения текущих фильтров} */
    MigrationTableModel sheet() { return sheet; }

    /** {@return нужно ли разворачивать компактную кнопку выбора под указателем мыши} */
    boolean hovered(int row, int column) { return input != null && input.hovered(row, column); }

    /** Подбирает ширину под имя контура, не позволяя слишком длинному имени занять всё окно. */
    private void columnWidths() {
        setAutoResizeMode(AUTO_RESIZE_OFF);
        FontMetrics font = getFontMetrics(getFont().deriveFont(Font.BOLD));
        for (int i = 0; i < getColumnCount(); i++) {
            TableColumn column = getColumnModel().getColumn(i);
            column.setMinWidth(JBUI.scale(i == 1 ? 155 : 110));
            int width = JBUI.scale(switch (i) { case 0 -> 184; case 1 -> 232; case 2 -> 150; default -> 162; });
            int name = font.stringWidth(getColumnName(i)) + JBUI.scale(i == 2 ? 28 : 64);
            column.setPreferredWidth(i < 2 ? width : Math.clamp(name, width, JBUI.scale(312)));
        }
    }

    /** Перемещает фокус между незаполненными целями, минуя уже заданные значения и строки автоматики. */
    void nextPending(int step) {
        int targetCount = getColumnCount() - MigrationTableModel.FIRST_TARGET;
        int cellCount = getRowCount() * targetCount;
        int index = getSelectedRow() * targetCount + Math.max(0, getSelectedColumn() - MigrationTableModel.FIRST_TARGET);
        for (int i = 0; i < cellCount; i++) {
            index = Math.floorMod(index + step, cellCount);
            int row = index / targetCount;
            int column = MigrationTableModel.FIRST_TARGET + index % targetCount;
            DecisionCell cell = sheet.cell(row, column);
            if (cell != null && cell.pending()) {
                select(row, column);
                return;
            }
        }
        if (step > 0) transferFocus();
        else transferFocusBackward();
    }

    /** Если места достаточно, колонки растягиваются на всё окно. Иначе появляется горизонтальная прокрутка. */
    @Override public boolean getScrollableTracksViewportWidth() {
        return getParent() != null && getParent().getWidth() >= getPreferredSize().width;
    }

    /** Двойной щелчок по новой цели принимает эталон. Редактор не должен перехватывать второе нажатие. */
    @Override public boolean editCellAt(int row, int column, EventObject event) {
        if (event instanceof MouseEvent mouse && mouse.getClickCount() > 1) {
            DecisionCell cell = sheet.cell(row, column);
            if (cell != null && cell.pending()) return false;
        }
        return super.editCellAt(row, column, event);
    }

    /** Возвращает полный путь и подсказку к действию. Содержимое конфигов не интерпретируется как HTML. */
    @Override public String getToolTipText(MouseEvent event) {
        return tooltip(sheet, rowAtPoint(event.getPoint()), columnAtPoint(event.getPoint()));
    }

    /** Формирует подсказку для обеих частей таблицы, включая ошибку контура и решение по родителю. */
    static String tooltip(MigrationTableModel sheet, int index, int column) {
        ParameterRow row = sheet.row(index);
        if (row == null || column < 0) return null;
        DecisionCell cell = sheet.cell(index, column);
        String label = " " + row.file().path() + "  ·  " + row.label();
        if (row.file().review() == null) return " " + row.file().path() + "  ·  " + row.file().error();
        if (cell == null) return column == 2 ? label + "  ·  " + DecisionCellRenderer.compact(row.reference()) : label;
        String context = label + "  ·  " + cell.target().name();
        if (cell.ownerKey() != null) return context + "  ·  Перейти к " + cell.ownerKey() + "  ·  " + cell.caption();
        if (row.automatic()) return context + "  ·  " + (cell.value().isEmpty() ? "Нет изменений" : cell.value());
        if (cell.existing() != null) return context + "  ·  " + cell.caption() + "  ·  Enter — изменить";
        if (cell.removal()) return context + "  ·  " + cell.change().path() + "  ·  " + cell.caption() + "  ·  Enter — выбор";
        if (cell.change() == null) return context + "  ·  Только чтение  ·  " + cell.value();
        return context + "  ·  " + (cell.pending() ? "Двойной щелчок — взять из эталона" : cell.caption()) + "  ·  Меню — Shift+F10";
    }

    /** Выделяет ячейку и показывает её целиком даже после горизонтальной прокрутки к дальней цели. */
    private void select(int row, int column) {
        changeSelection(row, column, false, false);
        scrollRectToVisible(getCellRect(row, column, true));
    }

    /** Возвращает текущую запись с учётом поиска и фильтра. */
    public ParameterRow row() {
        return sheet.row(getSelectedRow());
    }

    /** Переходит к нужному ключу того же файла и контура, не смешивая одинаковые имена разных каталогов. */
    public boolean goTo(ComparedFile file, String key, int column) {
        for (int i = 0; i < getRowCount(); i++) {
            ParameterRow row = sheet.row(i);
            if (row.file() == file && row.key().equals(key)) {
                select(i, column);
                requestFocusInWindow();
                return true;
            }
        }
        return false;
    }

    /** При клике по пути или эталону показывает первую доступную цель строки. */
    public DecisionCell cell() {
        ParameterRow row = sheet.row(getSelectedRow());
        if (row == null || row.cells().isEmpty()) return null;
        int column = getSelectedColumn();
        return row.cells().get(column < MigrationTableModel.FIRST_TARGET ? row.preferred() : column - MigrationTableModel.FIRST_TARGET);
    }

    /** Синхронизирует кнопки и diff только после восстановления выбора в обновлённой таблице. */
    private void changed(boolean adjusting) {
        input.cancelMenu();
        if (!adjusting && !refreshing) selection.run();
    }

    /** После решения переходит к соседнему контуру этой же строки или к ближайшей нерешённой строке. */
    public void filter(String search, boolean pending, boolean advance) {
        input.cancelMenu();
        int index = getSelectedRow(), column = getSelectedColumn();
        ParameterRow previous = sheet.row(index);
        refreshing = true;
        try {
            sheet.filter(search, pending);
            int next = sheet.restore(previous, index);
            if (next >= 0) {
                ParameterRow row = sheet.row(next);
                if (advance || column < 0 || !row.sameParameter(previous))
                    column = MigrationTableModel.FIRST_TARGET + row.preferred();
                select(next, column);
            }
        } finally {
            refreshing = false;
        }
        getTableHeader().repaint();
        selection.run();
    }

    /** Оставляет фокус в том же контуре при переходе от копирования файла к заполнению по полям и обратно. */
    public void selectTarget(TargetDecisions target) {
        for (int i = 0; i < getRowCount(); i++) {
            ParameterRow row = sheet.row(i);
            int position = row.file().targets().indexOf(target);
            if (position >= 0 && row.cells().get(position).change() != null) {
                select(i, MigrationTableModel.FIRST_TARGET + position);
                return;
            }
        }
    }

    /** Убирает редактор до изменения фильтра: после выбора строка может исчезнуть из модели. */
    @Override public void editingStopped(ChangeEvent event) {
        int row = getEditingRow(), column = getEditingColumn();
        if (getCellEditor() == null) return;
        Object value = getCellEditor().getCellEditorValue();
        removeEditor();
        sheet.setValueAt(value, row, column);
    }
}
