package dev.configpassage.idea.ui.table.grid;

import com.intellij.icons.AllIcons;
import com.intellij.util.ui.JBUI;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import dev.configpassage.idea.ui.table.model.ParameterRow;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Graphics;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.table.TableCellRenderer;

import static dev.configpassage.idea.ui.table.grid.TableColors.ACCENT;
import static dev.configpassage.idea.ui.table.grid.TableColors.ACTIVE_ROW;
import static dev.configpassage.idea.ui.table.grid.TableColors.DANGER;
import static dev.configpassage.idea.ui.table.grid.TableColors.DIVIDER;
import static dev.configpassage.idea.ui.table.grid.TableColors.FIELD;
import static dev.configpassage.idea.ui.table.grid.TableColors.FOCUS;
import static dev.configpassage.idea.ui.table.grid.TableColors.LINE;
import static dev.configpassage.idea.ui.table.grid.TableColors.MOCK;
import static dev.configpassage.idea.ui.table.grid.TableColors.MUTED;
import static dev.configpassage.idea.ui.table.grid.TableColors.REFERENCE;

/** Один переиспользуемый компонент для всех строк. Визуальные сокращения не меняют данные для копирования. */
final class DecisionCellRenderer extends JPanel implements TableCellRenderer {
    private final JLabel main = label(), detail = label(), action = label();
    private final JPanel text = new JPanel(new GridLayout(0, 1));
    private boolean selected, pending, firstInFile, fileColumn;

    /** Вертикальная компоновка нужна только для имени файла с каталогом и пояснений к зависимым полям. */
    DecisionCellRenderer() {
        super(new BorderLayout(JBUI.scale(4), 0));
        setBorder(JBUI.Borders.empty(3, 12));
        text.setOpaque(false);
        text.add(main);
        add(text);
        add(action, BorderLayout.EAST);
    }

    /** Любые строки YAML и имена каталогов выводятся буквально, включая префикс HTML. */
    private static JLabel label() {
        JLabel label = new JLabel();
        label.putClientProperty("html.disable", true);
        return label;
    }

    /** При прокрутке повторяет имя файла на первой видимой строке его группы. */
    @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean chosen,
                                                              boolean focus, int index, int column) {
        MigrationTableModel model = (MigrationTableModel) table.getModel();
        ParameterRow row = model.row(index);
        DecisionCell cell = model.cell(index, column);
        reset(table);
        highlight(table, row, cell, index, column);
        renderContent(table, row, cell, index, column, value.toString());
        getAccessibleContext().setAccessibleName(cell == null ? compact(value.toString()) : main.getText() + " · " + cell.caption());
        return this;
    }

    /** Активную цель определяет по текущему столбцу или первому доступному решению выбранной строки. */
    private void highlight(JTable table, ParameterRow row, DecisionCell cell, int index, int column) {
        MigrationTableModel model = (MigrationTableModel) table.getModel();
        firstInFile = index == 0 || model.row(index - 1).file() != row.file();
        fileColumn = column == 0;
        pending = cell != null && cell.pending();
        boolean current = table.getSelectedRow() == index;
        int active = table.getSelectedColumn();
        if (active < MigrationTableModel.FIRST_TARGET) active = row.preferred() + MigrationTableModel.FIRST_TARGET;
        selected = current && active == column && cell != null;
        setBackground(column == 2 ? REFERENCE : current && !fileColumn ? ACTIVE_ROW : table.getBackground());
    }

    /** Первая видимая строка группы содержит имя файла, даже если его начало ушло за верхний край. */
    private void renderContent(JTable table, ParameterRow row, DecisionCell cell, int index, int column, String value) {
        int width = table.getColumnModel().getColumn(column).getWidth() - JBUI.scale(26);
        if (fileColumn) {
            int top = Math.ceilDiv(table.getVisibleRect().y, table.getRowHeight());
            if (index == top || firstInFile && index > top) file(row.file().path(), width);
        } else if (row.file().review() == null) {
            main.setForeground("—".equals(value) ? MUTED : DANGER);
            main.setText(value);
        } else if (column == 1) {
            main.setText(tail(value.startsWith("$.") ? value.substring(2) : value, width, main));
            if (row.automatic()) main.setForeground(MUTED);
        } else if (column == 2) {
            main.setText(row.key().equals("$") ? "Файл целиком" : compact(value));
            main.setForeground(row.automatic() ? MUTED : ACCENT);
        } else {
            target(cell, row, value, table instanceof DecisionTable grid && grid.hovered(index, column));
        }
    }

    /** Очистка перед повторным использованием исключает перенос значков и подписей с соседней цели. */
    private void reset(JTable table) {
        main.setFont(table.getFont());
        main.setForeground(table.getForeground());
        main.setIcon(null);
        main.setBorder(null);
        main.setHorizontalAlignment(JLabel.LEADING);
        main.setText("");
        action.setIcon(null);
        detail.setFont(table.getFont().deriveFont(Math.max(10f, table.getFont().getSize2D() - 1)));
        detail.setForeground(MUTED);
        if (detail.getParent() != null) text.remove(detail);
    }

    /** Под именем файла остаётся путь от корня контура. Для корневого файла вторая строка не нужна. */
    private void file(String path, int width) {
        int slash = path.lastIndexOf('/');
        main.setFont(main.getFont().deriveFont(Font.BOLD));
        main.setText(tail(path.substring(slash + 1), width, main));
        if (slash >= 0) {
            detail.setText(tail(path.substring(0, slash), width, detail));
            text.add(detail);
        }
    }

    /** Различает текущее значение, ссылку на родителя, автоматику и явное решение пользователя. */
    private void target(DecisionCell cell, ParameterRow row, String value, boolean hovered) {
        main.setText(value.isEmpty() && row.automatic() ? "—" : compact(value));
        if (row.automatic()) {
            main.setForeground("Удаление".equals(value) ? DANGER : MUTED);
        } else if (cell.removal() || cell.owner() != null) {
            showContext(cell);
        } else if (cell.existing() != null && cell.decision() == null) {
            main.setForeground(hovered ? ACCENT : MUTED);
            action.setIcon(AllIcons.Nodes.Locked);
        } else if (cell.change() == null && cell.existing() == null) {
            main.setForeground(MUTED);
        } else {
            action.setIcon(AllIcons.General.ChevronDown);
            if (pending) showPending(cell, row, hovered);
            else showDecision(cell, row, value);
        }
    }

    /** Второй строкой показываем решение об удалении или ссылку на заменяемую родительскую ветку. */
    private void showContext(DecisionCell cell) {
        detail.setText(cell.caption());
        text.add(detail);
        if (cell.removal()) {
            action.setIcon(AllIcons.General.ChevronDown);
            if (pending || cell.decision().choice() == Choice.DELETE) detail.setForeground(DANGER);
        } else {
            main.setForeground(ACCENT);
            action.setIcon(AllIcons.General.ArrowUp);
        }
    }

    /** У обычной ячейки раскрывает подпись по наведению. Создание или заполнение файла обозначает сразу. */
    private void showPending(DecisionCell cell, ParameterRow row, boolean hovered) {
        main.setForeground(ACCENT);
        boolean wholeFile = row.key().equals("$");
        if (wholeFile) main.setText(cell.target().missingFile() ? "Создать…" : "Заполнить…");
        if (selected || hovered || wholeFile) {
            main.setBorder(JBUI.Borders.emptyLeft(4));
            return;
        }

        action.setIcon(null);
        main.setText("+");
        main.setFont(main.getFont().deriveFont(main.getFont().getSize2D() + 4));
        main.setHorizontalAlignment(JLabel.CENTER);
    }

    /** Отличает унаследованное поле копии от явно принятого эталона даже при одинаковом значении. */
    private void showDecision(DecisionCell cell, ParameterRow row, String value) {
        if (row.key().equals("$") && value.contains("\n")) main.setText("Файл целиком");
        if (cell.decision() == null) {
            main.setIcon(AllIcons.General.Copy);
            return;
        }
        switch (cell.decision().choice()) {
            case REFERENCE -> main.setIcon(AllIcons.General.GreenCheckmark);
            case CUSTOM -> main.setIcon(AllIcons.Actions.Edit);
            case SKIP -> main.setForeground(MUTED);
            case PLACEHOLDER -> {
                main.setForeground(MOCK);
                main.setIcon(AllIcons.General.TodoDefault);
            }
        }
    }

    /** Тонкие разделители обозначают группы файлов. Цветной контур остаётся только у активной цели. */
    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            int w = getWidth(), h = getHeight();
            g.setColor(DIVIDER);
            g.drawLine(w - 1, 0, w - 1, h);
            if (firstInFile || !fileColumn) {
                g.setColor(firstInFile ? LINE : DIVIDER);
                g.drawLine(0, 0, w, 0);
            }
            if (pending || selected) paintField(g, w, h);
        } finally {
            g.dispose();
        }
    }

    /** Подложка и рамка вычисляются в масштабе текущего монитора. */
    private void paintField(Graphics2D g, int width, int height) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int x = JBUI.scale(6), y = JBUI.scale(5), arc = JBUI.scale(10);
        g.setColor(selected ? FOCUS : FIELD);
        g.fillRoundRect(x, y, width - 2 * x, height - 2 * y, arc, arc);
        if (selected) {
            g.setColor(ACCENT);
            g.drawRoundRect(x, y, width - 2 * x - 1, height - 2 * y - 1, arc, arc);
        }
    }

    /** Ограничивает работу над длинным литералом первым фрагментом, полный текст остаётся в сравнении. */
    static String compact(String text) {
        if (text.isEmpty()) return "\"\"";
        String start = text.substring(0, Math.min(256, text.length())).strip();
        int end = start.indexOf('\n');
        if (end >= 0) return start.substring(0, end) + " …";
        return text.length() > 256 ? start + "…" : start;
    }

    /** При нехватке места оставляет видимым конечный ключ или имя файла. */
    private static String tail(String text, int width, JLabel label) {
        FontMetrics metrics = label.getFontMetrics(label.getFont());
        if (metrics.stringWidth(text) <= width) return text;
        int left = 0, right = text.length();
        while (left < right) {
            int middle = (left + right) >>> 1;
            if (metrics.stringWidth("…" + text.substring(middle)) > width) left = middle + 1;
            else right = middle;
        }
        return "…" + text.substring(left);
    }
}
