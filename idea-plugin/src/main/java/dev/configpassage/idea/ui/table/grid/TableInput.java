package dev.configpassage.idea.ui.table.grid;

import com.intellij.util.ui.JBUI;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import java.awt.Cursor;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.AbstractAction;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Команды мыши и клавиатуры для одной таблицы.
 * Для каждого действия заново запрашивает ячейку, поскольку после выбора фильтр может скрыть строку.
 */
final class TableInput extends MouseAdapter {
    private final DecisionTable table;
    private final CellMenu menu;
    private Timer menuTimer;
    private int hoverRow = -1;
    private int hoverColumn = -1;

    /** Вешает команды на таблицу. Вложенное поле ввода сохраняет собственную обработку Enter и пробела. */
    TableInput(DecisionTable table, CellMenu menu) {
        this.table = table;
        this.menu = menu;
        table.addMouseListener(this);
        table.addMouseMotionListener(this);
        bind(KeyEvent.VK_TAB, () -> table.nextPending(1));
        bind(KeyStroke.getKeyStroke("shift TAB"), "previousPending", () -> table.nextPending(-1));
        bind(KeyEvent.VK_CONTEXT_MENU, this::showMenu);
        bind(KeyEvent.VK_SPACE, () -> {
            if (table.cell() != null && table.cell().removal()) showMenu();
            else menu.decide().accept(Choice.REFERENCE, false);
        });
        bind(KeyEvent.VK_DELETE, menu.reset());
        bind(KeyEvent.VK_BACK_SPACE, menu.reset());
        bind(KeyEvent.VK_ENTER, this::edit);
        bind(KeyEvent.VK_F2, this::edit);
        table.getInputMap().put(KeyStroke.getKeyStroke("shift F10"), "decision." + KeyEvent.VK_CONTEXT_MENU);
    }

    /** Сохраняет одинаковое имя команды для обычной клавиши и её альтернативного сочетания. */
    private void bind(int keyCode, Runnable command) {
        bind(KeyStroke.getKeyStroke(keyCode, 0), "decision." + keyCode, command);
    }

    /** Отделяет регистрацию сочетания Swing от действия над выбранным параметром. */
    private void bind(KeyStroke key, String name, Runnable command) {
        table.getInputMap().put(key, name);
        table.getActionMap().put(name, new AbstractAction() {
            /** Выполняет команду в потоке событий открытого окна. */
            @Override public void actionPerformed(ActionEvent event) {
                cancelMenu();
                command.run();
            }
        });
    }

    /** Начинает ввод в ячейке или открывает полноценный редактор для составного значения. */
    private void edit() {
        DecisionCell cell = table.cell();
        if (cell == null) return;
        if (cell.ownerKey() != null) {
            menu.parent().run();
        } else if (cell.removal()) {
            showMenu();
        } else if (cell.change() != null || cell.existing() != null) {
            if (cell.inline() && table.editCellAt(table.getSelectedRow(), table.getSelectedColumn()))
                table.getEditorComponent().requestFocusInWindow();
            else menu.decide().accept(Choice.CUSTOM, false);
        }
    }

    /** Передаёт в меню действующие строку и контур непосредственно перед открытием. */
    private void showMenu() {
        menu.show(table, table.row(), table.cell());
    }

    /** Указывает, где доступны меню, быстрый выбор или переход к родительской ветке. */
    @Override public void mouseMoved(MouseEvent event) {
        hover(table.rowAtPoint(event.getPoint()), table.columnAtPoint(event.getPoint()));
        boolean actionable = actionAt(table.sheet().cell(hoverRow, hoverColumn), event);
        table.setCursor(Cursor.getPredefinedCursor(actionable ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
    }

    /** Убирает подсветку при выходе мыши из области данных. */
    @Override public void mouseExited(MouseEvent event) {
        hover(-1, -1);
        table.setCursor(Cursor.getDefaultCursor());
    }

    /** Второе нажатие отменяет одиночный щелчок до того, как меню перехватит отпускание мыши. */
    @Override public void mousePressed(MouseEvent event) { cancelMenu(); }

    /** При смене параметра или фильтра отложенное меню прежней цели больше не нужно. */
    void cancelMenu() {
        if (menuTimer != null) menuTimer.stop();
        menuTimer = null;
    }

    /** Для клика по центру пустой ячейки ждём системный интервал двойного щелчка. */
    private void deferMenu(DecisionCell cell) {
        Object interval = table.getToolkit().getDesktopProperty("awt.multiClickInterval");
        menuTimer = new Timer(interval instanceof Integer ms ? ms : 500, event -> {
            menuTimer = null;
            if (table.isFocusOwner() && table.cell() == cell && cell.pending()) showMenu();
        });
        menuTimer.setRepeats(false);
        menuTimer.start();
    }

    /** Стрелка и правая кнопка открывают меню сразу. Двойной щелчок подтверждает только выбранную цель. */
    @Override public void mouseClicked(MouseEvent event) {
        int row = table.rowAtPoint(event.getPoint());
        int column = table.columnAtPoint(event.getPoint());
        DecisionCell cell = table.sheet().cell(row, column);
        if (cell == null || table.isEditing() || !table.isEnabled() || event.getClickCount() > 2) return;

        boolean left = SwingUtilities.isLeftMouseButton(event);
        if (SwingUtilities.isRightMouseButton(event) || left && actionAt(cell, event)) {
            table.changeSelection(row, column, false, false);
            if (!left || cell.removal()) showMenu();
            else if (cell.pending() && event.getClickCount() == 2) menu.decide().accept(Choice.REFERENCE, false);
            else if (cell.pending() && !atArrow(event)) deferMenu(cell);
            else if (cell.ownerKey() != null) menu.parent().run();
            else if (cell.existing() != null && cell.decision() == null) menu.decide().accept(Choice.CUSTOM, false);
            else showMenu();
        } else if (left && event.getClickCount() == 2 && !cell.inline()) {
            menu.decide().accept(Choice.CUSTOM, false);
        }
    }

    /** У пустого поля доступна вся поверхность, у заполненного — область стрелки или замка справа. */
    private boolean actionAt(DecisionCell cell, MouseEvent event) {
        if (cell == null) return false;
        if (cell.ownerKey() != null || cell.pending() || cell.removal()) return true;
        if (cell.change() == null && cell.existing() == null) return false;
        return atArrow(event);
    }

    /** Область кнопки справа не зависит от ширины текста значения. */
    private boolean atArrow(MouseEvent event) {
        Rectangle bounds = table.getCellRect(table.rowAtPoint(event.getPoint()), table.columnAtPoint(event.getPoint()), true);
        return event.getX() >= bounds.getMaxX() - JBUI.scale(34);
    }

    /** Перерисовывает только ячейки, между которыми перешёл указатель. */
    private void hover(int row, int column) {
        if (hovered(row, column)) return;
        if (hoverRow >= 0) table.repaint(table.getCellRect(hoverRow, hoverColumn, true));
        hoverRow = row;
        hoverColumn = column;
        if (row >= 0) table.repaint(table.getCellRect(row, column, true));
    }

    /** {@return находится ли указатель над указанной ячейкой видимой области} */
    boolean hovered(int row, int column) {
        return row == hoverRow && column == hoverColumn;
    }
}
