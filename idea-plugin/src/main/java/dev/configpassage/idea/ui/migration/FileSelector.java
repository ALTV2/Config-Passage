package dev.configpassage.idea.ui.migration;

import java.util.List;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;

/** Очередь относительных путей. Только выбор пользователя запускает повторное чтение файла. */
final class FileSelector extends JComboBox<String> {
    private boolean updating;

    /** Задаёт постоянное имя для чтения с экрана и ширину для путей вложенных сервисов. */
    FileSelector() {
        getAccessibleContext().setAccessibleName("Файл миграции");
        setPrototypeDisplayValue("services/orders/application.yaml");
    }

    /** Вызывает обработчик после выбора пути, пока модель списка остаётся прежней. */
    void onSelection(Runnable select) {
        addActionListener(event -> {
            if (!updating) select.run();
        });
    }

    /** Загружает результат сканирования и восстанавливает путь, если он всё ещё требует миграции. */
    void replace(List<String> paths, String previous) {
        updateModel(() -> {
            setModel(new DefaultComboBoxModel<>(paths.toArray(String[]::new)));
            if (previous != null && paths.contains(previous)) setSelectedItem(previous);
        });
        setEnabled(!paths.isEmpty());
    }

    /** Удаляет обработанный путь и выбирает соседа справа или последний оставшийся файл. */
    void advance() {
        int index = getSelectedIndex();
        updateModel(() -> {
            removeItemAt(index);
            if (getItemCount() > 0) setSelectedIndex(Math.min(index, getItemCount() - 1));
        });
        setEnabled(getItemCount() > 0);
    }

    /** Подавляет промежуточные события Swing, чтобы обработчик увидел только окончательный выбор. */
    private void updateModel(Runnable update) {
        updating = true;
        try {
            update.run();
        } finally {
            updating = false;
        }
    }
}
