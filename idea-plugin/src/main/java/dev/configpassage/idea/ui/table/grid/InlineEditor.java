package dev.configpassage.idea.ui.table.grid;

import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import java.awt.Component;
import java.util.function.Consumer;
import javax.swing.DefaultCellEditor;
import javax.swing.JTable;
import javax.swing.JTextField;

/** Короткий ввод проверяется до сохранения. Escape возвращает предыдущее решение. */
final class InlineEditor extends DefaultCellEditor {
    private final Consumer<String> error;
    private String path, initial;

    /** Обычное текстовое поле использует клавиатурные команды редактора ячейки Swing. */
    InlineEditor(Consumer<String> error) {
        super(new JTextField());
        this.error = error;
        setClickCountToStart(2);
    }

    /** При открытии выделяет исходное значение для замены одним вводом. */
    @Override public Component getTableCellEditorComponent(JTable table, Object value, boolean selected, int row, int column) {
        DecisionCell cell = ((MigrationTableModel) table.getModel()).cell(row, column);
        path = cell.change().referencePath();
        initial = cell.initialText();
        JTextField field = (JTextField) super.getTableCellEditorComponent(table, initial, selected, row, column);
        field.selectAll();
        return field;
    }

    /** Оставляет неверный ввод доступным для исправления, не подменяя его прежним значением. */
    @Override public boolean stopCellEditing() {
        String yaml = getCellEditorValue().toString();
        if (yaml.equals(initial)) {
            cancelCellEditing();
            return true;
        }
        try {
            if (yaml.length() > 4096) throw new IllegalArgumentException("Для длинного текста используйте «Ввести своё…»");
            MigrationPlan.parseCustom(path, yaml, () -> {});
        } catch (IllegalArgumentException invalid) {
            error.accept(invalid.getMessage());
            return false;
        }
        return super.stopCellEditing();
    }
}
