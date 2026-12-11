package dev.configpassage.idea.ui.table.grid;

import com.intellij.ui.JBColor;
import com.intellij.util.ui.JBUI;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.table.TableCellRenderer;

/** Заголовки целей показывают, сколько значений ещё нужно выбрать во всей колонке. */
final class ColumnHeader extends JPanel implements TableCellRenderer {
    private static final Color SURFACE = new JBColor(0xF5F6F8, 0x2B2D30);
    private final JLabel name = new JLabel(), count = new JLabel();
    private final MigrationTableModel model;

    /** Имя контура может содержать произвольный текст. Не допускает разметку в заголовке. */
    ColumnHeader(MigrationTableModel model) {
        super(new BorderLayout(JBUI.scale(4), 0));
        this.model = model;
        setPreferredSize(JBUI.size(120, Math.max(34, getFontMetrics(name.getFont()).getHeight() + 16)));
        name.putClientProperty("html.disable", true);
        count.setForeground(TableColors.ACCENT);
        add(name);
        add(count, BorderLayout.EAST);
    }

    /** Счётчик остаётся виден при фильтрации, чтобы не принять скрытые задачи за решённые. */
    @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                              boolean focus, int row, int column) {
        int pending = model.pending(column);
        setBackground(column == 2 ? TableColors.REFERENCE : SURFACE);
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 1, TableColors.LINE),
                JBUI.Borders.empty(0, 12)));
        name.setText(value.toString());
        name.setForeground(column == 2 ? TableColors.ACCENT : table.getForeground());
        name.setFont(table.getFont().deriveFont(Font.BOLD));
        count.setText(pending > 0 ? Integer.toString(pending) : "");
        String tip = value + (pending == 0 ? "" : "  ·  Осталось выбрать: " + pending);
        setToolTipText(" " + tip);
        getAccessibleContext().setAccessibleName(tip);
        return this;
    }
}
