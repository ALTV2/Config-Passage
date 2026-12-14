package dev.configpassage.idea.ui.migration;

import dev.configpassage.idea.ui.support.WindowSizeButton;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JTabbedPane;

import static dev.configpassage.idea.ui.support.DialogControls.button;
import static dev.configpassage.idea.ui.support.DialogControls.withSide;

/** Шапка очереди, рабочие вкладки и состояния ожидания, ошибки или завершения. */
final class MigrationView extends JPanel {
    final FileSelector files = new FileSelector();
    final TargetTabs tabs = new TargetTabs();
    final WindowSizeButton sizeButton = new WindowSizeButton();
    final JCheckBox reorder = new JCheckBox("Порядок как в эталоне", true);
    private final JButton next;
    private final JLabel progress = new JLabel();
    private final JLabel status = statusLabel();
    private final JLabel message = statusLabel();
    private final JProgressBar spinner = new JProgressBar();
    private final CardLayout layout = new CardLayout();
    private final JPanel body = new JPanel(layout);
    private final JPanel reviewStatus = new JPanel(new BorderLayout(8, 0));

    /** Размещает навигацию по файлам сверху, состояние выбранного файла и прогресс очереди снизу. */
    MigrationView(String reference, int targetCount) {
        super(new BorderLayout(0, 10));
        next = button("Следующий контур", tabs::selectNextPending);
        next.getAccessibleContext().setAccessibleName("Следующий контур");
        if (targetCount > 4) tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        tabs.getAccessibleContext().setAccessibleName("Целевые контуры");
        progress.getAccessibleContext().setAccessibleName("Прогресс очереди");
        add(withSide(header(reference), BorderLayout.LINE_END, sizeButton), BorderLayout.NORTH);
        // Минимальная ширина редактора diff растёт при разворачивании и мешает вернуть прежний размер окна.
        body.setMinimumSize(new Dimension(700, 320));
        body.add(tabs, "review");
        body.add(messagePanel(), "message");
        add(body);
        add(footer(), BorderLayout.SOUTH);

        setPreferredSize(new Dimension(1050, 575));
        message("Проверка YAML-файлов…", true);
    }

    /** Размещает прогресс очереди рядом с сообщением и переходом к следующему контуру. */
    private JPanel footer() {
        JPanel footer = new JPanel(new BorderLayout(8, 0));
        reviewStatus.add(status);
        reviewStatus.add(next, BorderLayout.LINE_END);
        footer.add(reviewStatus);
        footer.add(progress, BorderLayout.LINE_END);
        return footer;
    }

    /** Связывает относительный путь с эталоном и действиями над очередью. */
    private JPanel header(String reference) {
        JPanel panel = new JPanel(new BorderLayout(8, 0));
        JLabel label = new JLabel("Файл из " + reference);
        label.setLabelFor(files);
        panel.add(label, BorderLayout.LINE_START);
        panel.add(files);
        panel.add(reorder, BorderLayout.LINE_END);
        return panel;
    }

    /** В отсутствие открытого файла показывает сообщение в центре рабочей области. */
    private JPanel messagePanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints cell = new GridBagConstraints();
        cell.gridy = 0;
        panel.add(message, cell);
        cell.gridy++;
        cell.insets = new Insets(10, 0, 0, 0);
        spinner.setPreferredSize(new Dimension(140, 5));
        panel.add(spinner, cell);
        return panel;
    }

    /** Даёт средства чтения с экрана и UI-тестам один ориентир в каждом состоянии окна. */
    private static JLabel statusLabel() {
        JLabel label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.getAccessibleContext().setAccessibleName("Состояние переноса");
        return label;
    }

    /** Показывает ожидание или конечное сообщение и скрывает недоступные действия над файлом. */
    void message(String text, boolean busy) {
        message.setText(text);
        message.setToolTipText(text);
        spinner.setIndeterminate(busy);
        spinner.setVisible(busy);
        reviewStatus.setVisible(false);
        layout.show(body, "message");
    }

    /** Обновляет общий статус, поясняет адрес перехода, сохраняет выбор пользователя на вкладках. */
    void review(String text, String destination) {
        status.setText(text);
        status.setToolTipText(text);
        next.setVisible(destination != null);
        if (destination != null) {
            next.setText("Перейти в " + destination);
            next.setToolTipText("Открыть контур " + destination + " в этом файле");
        }
        spinner.setIndeterminate(false);
        layout.show(body, "review");
        reviewStatus.setVisible(true);
    }

    /** Обновляет счётчик после пересчёта очереди и после применения одного файла. */
    void progress(int completed, int remaining) {
        int total = completed + remaining;
        progress.setText(total == 0 ? "" : "Обработано файлов: " + completed + " из " + total);
    }
}
