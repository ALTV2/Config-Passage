package dev.configpassage.core.enums;

/** Способ заполнения добавляемого узла. */
public enum Choice {
    /** Перенести значение эталона вместе с его YAML-типом. */
    REFERENCE,
    /** Вставить заглушку вместо значения эталона. */
    PLACEHOLDER,
    /** Использовать введённое вручную значение YAML или текст литерала. */
    CUSTOM;

    /** Строковое значение, которым можно заполнить новый узел любого типа. */
    public static final String PLACEHOLDER_TEXT = "TODO MOCK";
}
