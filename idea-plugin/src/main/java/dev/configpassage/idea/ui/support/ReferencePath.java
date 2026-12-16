package dev.configpassage.idea.ui.support;

import java.awt.BorderLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

/** Показывает копируемый путь от корня исходного или целевого документа. Длинные пути переносятся по ширине окна. */
public final class ReferencePath extends JPanel {
    private final JLabel label = new JLabel();
    private final JTextArea value = new JTextArea();

    /** Создаёт строку над YAML-фрагментом. При просмотре всего файла путь отсутствует. */
    public ReferencePath(String path) {
        super(new BorderLayout(8, 0));
        label.setVerticalAlignment(JLabel.TOP);
        label.setLabelFor(value);
        value.setEditable(false);
        value.setOpaque(false);
        value.setBorder(null);
        value.setLineWrap(true);
        value.setFont(label.getFont());
        add(label, BorderLayout.LINE_START);
        add(value);
        showPath(path, false);
    }

    /** Меняет путь при выборе параметра. Повторный расчёт того же фрагмента сохраняет выделенный текст. */
    public void showPath(String path, boolean inTarget) {
        setVisible(path != null);
        label.setText(inTarget ? "Путь в цели" : "Путь в эталоне");
        value.getAccessibleContext().setAccessibleName(label.getText());
        if (path != null && !path.equals(value.getText())) {
            value.setText(path);
            value.setCaretPosition(0);
        }
    }
}
