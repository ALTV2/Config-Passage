package dev.configpassage.core.yaml.embedded;

import dev.configpassage.core.yaml.YamlDocument.Node;

/** Вложенная коллекция для общего алгоритма сравнения. Способ записи определяется исходным форматом цели. */
public interface EmbeddedDocument {
    /** {@return объект или список без внешней текстовой обёртки} */
    Node root();

    /** Собирает тело литерала в исходном формате, сохраняя обёртку цели и проверяя отмену. */
    String replaceRoot(Node root, Runnable check);
}
