package dev.configpassage.idea.ui.table.grid;

import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import java.awt.Dimension;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.TableColumn;

/** При нехватке ширины оставляет файл, ключ и эталон слева от прокручиваемых контуров. */
public final class TableScrollPane extends JScrollPane {
    private final DecisionTable table;
    private final JBTable context;
    private final int[] widths = new int[MigrationTableModel.FIRST_TARGET];
    private int firstRow;

    /** Обе части используют одни данные и одну модель выделения строк. Прокрутку по вертикали связывает Swing. */
    public TableScrollPane(DecisionTable table) {
        super(table);
        this.table = table;
        context = new PinnedColumns(table);
        setMinimumSize(JBUI.size(400, 100));
        getViewport().addChangeListener(event -> repaintFile());
        addComponentListener(new ComponentAdapter() {
            /** Возвращает обычную таблицу, когда все цели снова помещаются без прокрутки. */
            @Override public void componentResized(ComponentEvent event) { layoutColumns(); }
        });
    }

    /** Первая видимая строка большой группы всегда подписана, даже при прокрутке с переносом пикселей. */
    private void repaintFile() {
        int row = Math.ceilDiv(getViewport().getViewPosition().y, table.getRowHeight());
        if (row == firstRow) return;
        firstRow = row;
        JTable owner = getCorner(UPPER_LEFT_CORNER) == null ? table : context;
        owner.repaint(0, 0, owner.getColumnModel().getColumn(0).getWidth(), owner.getHeight());
    }

    /** Использует сохранённую ширину скрытых колонок при расчёте места для всей таблицы. */
    private int requiredWidth(boolean pinned) {
        int needed = JBUI.scale(20);
        for (int i = 0; i < table.getColumnCount(); i++)
            needed += pinned && i < widths.length ? widths[i] : table.getColumnModel().getColumn(i).getPreferredWidth();
        return needed;
    }

    /** Индексы столбцов сохраняются при изменении размера окна, поэтому выбор остаётся на прежнем контуре. */
    private void layoutColumns() {
        boolean pinned = getCorner(UPPER_LEFT_CORNER) != null;
        boolean overflow = getWidth() < requiredWidth(pinned);
        if (pinned != overflow) {
            for (int i = 0; i < widths.length; i++) pin(i, overflow);
            setRowHeaderView(overflow ? context : null);
            setCorner(UPPER_LEFT_CORNER, overflow ? context.getTableHeader() : null);
        }
        if (overflow) {
            int width = Math.min(JBUI.scale(566), getWidth() / 2);
            context.setPreferredScrollableViewportSize(new Dimension(width, 0));
            context.revalidate();
        }
        if (pinned != overflow) {
            table.revalidate();
            revalidate();
        }
    }

    /** Сохраняет выбранную пользователем ширину до следующего разворачивания окна. */
    private void pin(int index, boolean pinned) {
        TableColumn column = table.getColumnModel().getColumn(index);
        if (pinned) {
            widths[index] = column.getPreferredWidth();
            context.getColumnModel().getColumn(index).setPreferredWidth(widths[index]);
            column.setMinWidth(0);
            column.setMaxWidth(0);
        } else {
            column.setMaxWidth(Integer.MAX_VALUE);
            column.setMinWidth(JBUI.scale(index == 1 ? 155 : 110));
            column.setPreferredWidth(widths[index]);
            column.setWidth(widths[index]);
        }
    }
}
