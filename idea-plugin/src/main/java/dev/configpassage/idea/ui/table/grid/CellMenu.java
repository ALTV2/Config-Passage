package dev.configpassage.idea.ui.table.grid;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.idea.ui.decisions.DecisionButtons;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import dev.configpassage.idea.ui.table.model.ParameterRow;
import java.awt.Rectangle;
import java.util.function.BiConsumer;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

/**
 * Собирает меню заново при каждом открытии, учитывая текущее состояние ячейки и соседних контуров.
 * @param decide выбор значения для одной цели или всех нерешённых целей этой строки
 * @param reset отмена решения для текущей ячейки
 * @param fields переключение между копированием файла целиком и заполнением по полям
 * @param parent переход к родительской ветке, от которой зависит значение ячейки
 */
public record CellMenu(BiConsumer<Choice, Boolean> decide, Runnable reset, Runnable fields, Runnable parent) {
    /** Рисует меню рядом с активной ячейкой. Для существующего значения доступна только локальная правка. */
    void show(DecisionTable table, ParameterRow row, DecisionCell cell) {
        if (cell == null || !table.isEnabled() || table.isEditing()) return;
        JPopupMenu menu = commands(row, cell);
        if (menu.getComponentCount() == 0) return;

        int column = table.getSelectedColumn();
        if (column < MigrationTableModel.FIRST_TARGET) column = MigrationTableModel.FIRST_TARGET + row.preferred();
        Rectangle bounds = table.getCellRect(table.getSelectedRow(), column, true);
        table.scrollRectToVisible(bounds);
        menu.show(table, bounds.x, bounds.y + bounds.height);
    }

    /** У зависимого поля доступен только переход к предку. Общая команда нужна при наличии других открытых целей. */
    private JPopupMenu commands(ParameterRow row, DecisionCell cell) {
        JPopupMenu menu = new JPopupMenu();
        if (cell.ownerKey() != null) menu.add(item("Перейти к решению", parent));
        if (cell.existing() != null) {
            menu.add(item("Изменить значение…", () -> decide.accept(Choice.CUSTOM, false)));
            if (cell.decision() != null) menu.add(item("Сбросить", reset));
        }
        if (cell.change() == null) return menu;

        choices(menu, cell, false);
        if (!cell.removal() && row.pending() > (cell.pending() ? 1 : 0)) addShared(menu, cell);
        if (cell.decision() != null) menu.add(item("Сбросить", reset));
        if (cell.target().canExpand()) {
            menu.addSeparator();
            menu.add(item(cell.target().byField() ? "Файл целиком" : "Выбрать по полям", fields));
        }
        return menu;
    }

    /** Выделяет общие действия в подменю, чтобы не перепутать их с выбором текущего контура. */
    private void addShared(JPopupMenu menu, DecisionCell cell) {
        JMenu shared = new JMenu("Для всех нерешённых контуров");
        choices(shared.getPopupMenu(), cell, true);
        menu.addSeparator();
        menu.add(shared);
    }

    /** Решение для всех затрагивает только незаполненные ячейки этой строки, включая невидимые столбцы. */
    private void choices(JPopupMenu menu, DecisionCell cell, boolean shared) {
        for (Choice choice : cell.removal() ? DecisionButtons.REMOVAL : DecisionButtons.CHOICES) {
            JMenuItem action = item(DecisionButtons.label(choice), () -> decide.accept(choice, shared));
            if (choice == Choice.PLACEHOLDER) action.setToolTipText("Записать «" + cell.target().plan().placeholder() + "»");
            menu.add(action);
        }
    }

    /** Связывает пункт меню с тем же действием, которое используется с клавиатуры. */
    private static JMenuItem item(String label, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(event -> action.run());
        return item;
    }
}
