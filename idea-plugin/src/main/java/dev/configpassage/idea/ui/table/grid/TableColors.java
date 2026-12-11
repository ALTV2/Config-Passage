package dev.configpassage.idea.ui.table.grid;

import com.intellij.ui.JBColor;
import java.awt.Color;

/** Парные цвета светлой и тёмной тем для ячеек, заголовков и переключателей сравнения. */
public final class TableColors {
    public static final Color ACCENT = new JBColor(0x245EAE, 0x91BEFF);
    static final Color REFERENCE = new JBColor(0xF2F6FB, 0x222730);
    static final Color LINE = new JBColor(0xD6DBE2, 0x3D4046);
    public static final Color MUTED = new JBColor(0x626B78, 0xA1A7B1);
    static final Color DIVIDER = new JBColor(0xEBEDF0, 0x2C2F34);
    static final Color FOCUS = new JBColor(0xE5F0FF, 0x263953);
    static final Color ACTIVE_ROW = new JBColor(0xF6F9FF, 0x222830);
    static final Color FIELD = new JBColor(0xF2F5FA, 0x2A3039);
    static final Color MOCK = new JBColor(0x875000, 0xE9B96C);
    static final Color DANGER = new JBColor(0xB23834, 0xFF9189);

    /** Все значения выбирают вариант цвета по активной теме IDEA. */
    private TableColors() {}
}
