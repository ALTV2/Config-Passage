package dev.configpassage.idea.ui.environments;

import com.intellij.openapi.project.Project;
import com.intellij.util.ui.JBUI;
import dev.configpassage.core.enums.ArrayRemoval;
import dev.configpassage.core.environment.EnvironmentConfig.Fields;
import java.awt.BorderLayout;
import java.util.List;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.UIManager;

import static dev.configpassage.idea.ui.support.DialogControls.heading;
import static dev.configpassage.idea.ui.support.DialogControls.withSide;
import static java.awt.BorderLayout.NORTH;
import static java.awt.BorderLayout.SOUTH;

/** Показывает те же настройки, что и YAML, без необходимости знать синтаксис файла. */
final class SettingsForm extends JPanel {
    private final EnvironmentTable environments;
    private final JTextArea exclusions = new JTextArea(3, 32);
    private final JTextArea placeholder = new JTextArea(2, 32);
    private final JComboBox<ArrayRemoval> arrayRemoval = new JComboBox<>(ArrayRemoval.values());

    /** Собирает таблицу контуров и общие настройки обоих режимов миграции. */
    SettingsForm(Project project) {
        super(new BorderLayout(0, 10));
        setBorder(JBUI.Borders.emptyTop(10));
        environments = new EnvironmentTable(project);
        add(withSide(environments, NORTH, new JLabel("Пути считаются от папки проекта. Можно указать полный путь.")));

        JPanel masks = field("Исключения", exclusions, "Маски исключений");
        masks.add(hint("По одной маске на строку. Например, **/local.yaml или generated/**."), SOUTH);
        JPanel marker = field("Текст заглушки", placeholder, "Текст заглушки");
        JPanel options = new JPanel(new BorderLayout(0, 10));
        options.add(masks, NORTH);
        options.add(withSide(marker, SOUTH, arrayRemovalRow()));
        options.add(hint("Изменения в форме переформатируют YAML и удалят комментарии."), SOUTH);
        add(options, SOUTH);
    }

    /** Связывает русские подписи с режимами по значению, независимо от их порядка в списке. */
    private JPanel arrayRemovalRow() {
        JLabel label = heading("Если элемента массива нет в эталоне");
        label.setLabelFor(arrayRemoval);
        arrayRemoval.setSelectedItem(ArrayRemoval.CONFIRM);
        arrayRemoval.setToolTipText("При удалении самого ключа из эталона весь массив удалится автоматически.");
        DefaultListCellRenderer renderer = new DefaultListCellRenderer();
        arrayRemoval.setRenderer((list, mode, index, selected, focus) -> {
            String title = switch (mode) {
                case null -> "";
                case AUTO -> "Удалять автоматически";
                case CONFIRM -> "Удалять с подтверждением";
                case KEEP -> "Не удалять";
            };
            return renderer.getListCellRendererComponent(list, title, index, selected, focus);
        });
        return withSide(arrayRemoval, BorderLayout.WEST, label);
    }

    /** Связывает заголовок с полем для навигации с клавиатуры и программ чтения экрана. */
    private static JPanel field(String title, JTextArea input, String accessibleName) {
        JLabel label = heading(title);
        label.setLabelFor(input);
        input.getAccessibleContext().setAccessibleName(accessibleName);
        return withSide(new JScrollPane(input), NORTH, label);
    }

    /** Возвращает второстепенный текст в цвете подсказок выбранной темы IDEA. */
    private static JComponent hint(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(UIManager.getColor("Label.infoForeground"));
        return label;
    }

    /** Подставляет данные из проверенного YAML без разрешения относительных путей. */
    void load(Fields fields) {
        environments.load(fields.directories());
        exclusions.setText(String.join("\n", fields.masks()));
        placeholder.setText(fields.placeholder());
        arrayRemoval.setSelectedItem(fields.arrayRemoval());
        exclusions.setCaretPosition(0);
        placeholder.setCaretPosition(0);
    }

    /** {@return настройки в формате YAML, пустые строки между масками не считаются правилами} */
    String yaml() {
        List<String> masks = exclusions.getText().lines().filter(line -> !line.isBlank()).toList();
        return new Fields(environments.directories(), masks, placeholder.getText(),
                (ArrayRemoval) arrayRemoval.getSelectedItem()).yaml();
    }
}
