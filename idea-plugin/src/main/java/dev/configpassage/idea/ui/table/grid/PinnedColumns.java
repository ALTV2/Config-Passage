package dev.configpassage.idea.ui.table.grid;

import com.intellij.ui.table.JBTable;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import java.awt.Dimension;
import java.awt.event.MouseEvent;

/**
 * Закреплённая область использует ту же модель строк и то же выделение, что и контуры.
 * В ней нет копий решений, редакторов и собственных фильтров.
 */
final class PinnedColumns extends JBTable {
    /** Оставляет только файл, ключ и эталон. Порядок и высота строк всегда совпадают с основной таблицей. */
    PinnedColumns(DecisionTable table) {
        super(table.sheet());
        while (getColumnCount() > MigrationTableModel.FIRST_TARGET)
            removeColumn(getColumnModel().getColumn(MigrationTableModel.FIRST_TARGET));

        DecisionTable.configureColumns(this, table.sheet());
        setRowHeight(table.getRowHeight());
        setSelectionModel(table.getSelectionModel());
        getAccessibleContext().setAccessibleName("Файл, ключ и эталон");
    }

    /** Высота следует за моделью, поэтому последний файл доступен и после смены фильтра. */
    @Override public Dimension getPreferredSize() {
        Dimension size = super.getPreferredSize();
        if (getParent() != null) size.width = getParent().getWidth();
        return size;
    }

    /** Показывает тот же путь и текст, что и колонка до закрепления. */
    @Override public String getToolTipText(MouseEvent event) {
        return DecisionTable.tooltip((MigrationTableModel) getModel(), rowAtPoint(event.getPoint()), columnAtPoint(event.getPoint()));
    }
}
