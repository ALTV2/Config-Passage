package dev.configpassage.idea.ui.environments;

import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;

import static dev.configpassage.idea.ui.support.DialogControls.button;

/** Редактирует имена и корни контуров в порядке, в котором они появятся при выборе целей. */
final class EnvironmentTable extends JPanel {
    private final DefaultTableModel rows = new DefaultTableModel(new String[]{"Контур", "Корневая папка"}, 0);
    private final JBTable table = new JBTable(rows);

    /** Сохраняет правки в текущей ячейке даже при переходе сразу к кнопке сохранения. */
    EnvironmentTable(Project project) {
        super(new BorderLayout(0, 4));
        table.getAccessibleContext().setAccessibleName("Контуры");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getTableHeader().setReorderingAllowed(false);
        table.setPreferredScrollableViewportSize(JBUI.size(570, 144));
        table.getColumnModel().getColumn(0).setPreferredWidth(JBUI.scale(150));
        table.getColumnModel().getColumn(1).setPreferredWidth(JBUI.scale(420));
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        add(new JScrollPane(table));
        add(actions(project), BorderLayout.SOUTH);
    }

    /** Кнопки выбора папки и удаления доступны только при выделенной строке. */
    private JPanel actions(Project project) {
        JButton choose = button("Выбрать папку…", () -> chooseDirectory(project));
        JButton remove = button("Удалить", this::removeRow);
        choose.setEnabled(false);
        remove.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(event -> {
            boolean selected = table.getSelectedRow() >= 0;
            choose.setEnabled(selected);
            remove.setEnabled(selected);
        });

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
        buttons.add(button("Добавить", this::addRow));
        buttons.add(choose);
        buttons.add(remove);
        return buttons;
    }

    /** Заменяет строки при переходе из YAML и выделяет первый контур. */
    void load(Map<String, String> directories) {
        rows.setRowCount(0);
        directories.forEach((name, path) -> rows.addRow(new Object[]{name, path}));
        if (rows.getRowCount() > 0) table.setRowSelectionInterval(0, 0);
    }

    /** Проверяет повторы до преобразования списка в карту, чтобы не потерять строку с тем же именем. */
    Map<String, String> directories() {
        finishEditing();
        Map<String, String> result = new LinkedHashMap<>();
        for (int row = 0; row < rows.getRowCount(); row++) {
            String name = cell(row, 0);
            String directory = cell(row, 1);
            if (name.isBlank()) throw new IllegalArgumentException("Укажите имя контура в строке " + (row + 1));
            if (directory.isBlank()) throw new IllegalArgumentException("Укажите папку контура «" + name + "»");
            if (result.putIfAbsent(name, directory) != null)
                throw new IllegalArgumentException("Имя контура «" + name + "» повторяется");
        }
        return result;
    }

    /** {@return содержимое текстовой ячейки без изменения пробелов в пути} */
    private String cell(int row, int column) {
        return rows.getValueAt(row, column).toString();
    }

    /** Переносит текст из активного редактора ячейки в модель таблицы. */
    private void finishEditing() {
        if (table.isEditing()) table.getCellEditor().stopCellEditing();
    }

    /** Открывает новую строку для ввода имени и делает её видимой в длинном списке. */
    private void addRow() {
        finishEditing();
        int row = rows.getRowCount();
        rows.addRow(new Object[]{"", ""});
        table.changeSelection(row, 0, false, false);
        if (table.editCellAt(row, 0)) table.getEditorComponent().requestFocusInWindow();
    }

    /** Удаляет выбранную строку и оставляет выделение на ближайшем контуре. */
    private void removeRow() {
        finishEditing();
        int row = table.getSelectedRow();
        rows.removeRow(row);
        int next = Math.min(row, rows.getRowCount() - 1);
        if (next >= 0) table.setRowSelectionInterval(next, next);
    }

    /** Внутри проекта сохраняет переносимый относительный путь, для внешней папки — абсолютный. */
    private void chooseDirectory(Project project) {
        finishEditing();
        int row = table.getSelectedRow();
        String root = project.getBasePath();
        if (root == null) return;

        Path base = Path.of(root);
        VirtualFile start = initialDirectory(base, cell(row, 1));
        FileChooser.chooseFile(FileChooserDescriptorFactory.singleDir(), project, this, start, file -> {
            Path selected = file.toNioPath();
            Path path = selected.startsWith(base) ? base.relativize(selected) : selected;
            String value = path.toString().replace(File.separatorChar, '/');
            rows.setValueAt(value.isEmpty() ? "." : value, row, 1);
        });
    }

    /** При ошибке в пути предлагает начать выбор папки от корня проекта. */
    private static VirtualFile initialDirectory(Path base, String text) {
        LocalFileSystem files = LocalFileSystem.getInstance();
        try {
            VirtualFile folder = files.findFileByNioFile(base.resolve(text).normalize());
            if (folder != null && folder.isDirectory()) return folder;
        } catch (InvalidPathException ignored) {
            // Выбор существующей папки позволяет исправить незавершённый путь.
        }
        return files.findFileByNioFile(base);
    }
}
