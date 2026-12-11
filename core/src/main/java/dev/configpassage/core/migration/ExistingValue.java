package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;

/**
 * Существующее значение одной строки таблицы. Для отображения достаточно короткой подписи.
 * Полный текст для редактора берётся из узла цели, поэтому многоточие в ячейке не попадает в файл.
 */
public final class ExistingValue {
    private final ComparedNode node;
    private final String path;
    private final String summary;

    /** Связывает исходный узел цели с путём эталона, общим для всех контуров. */
    ExistingValue(ComparedNode node, String path, String summary) {
        this.node = node;
        this.path = path;
        this.summary = summary;
    }

    /** {@return исходный путь цели с индексами до перестановки элементов списка} */
    String targetPath() { return node.path; }

    /** {@return адрес видимой строки в координатах эталона} */
    public String path() { return path; }

    /** {@return краткая подпись ячейки без внешних комментариев поля} */
    public String summary() { return summary; }

    /** Передаёт редактору локальное значение без сокращений и сохраняет текстовый режим литерала. */
    public Change editor(Runnable check) {
        boolean literal = node.target.isLiteralString();
        String input = literal ? node.target.value : YamlLayout.fragment(node.target, check);
        return new Change(node.path, path, path, input, input, literal);
    }

    /** Показывает текущую цель и её новую версию в контексте исходного поля или элемента списка. */
    public ChangeDiff diff(Decision decision, Runnable check) {
        Node after = decision == null ? node.target : replace(decision, check);
        return BranchPreview.compare(node, node.target, after, check);
    }

    /** Принимает только ручной ввод и сохраняет внешние комментарии целевого поля. */
    Node replace(Decision decision, Runnable check) {
        if (decision.choice() != Choice.CUSTOM || decision.literalText() != node.target.isLiteralString())
            throw new IllegalArgumentException(path + " · ожидается ручной ввод для существующего значения");
        if (decision.literalText()) return node.target.withLiteralText(decision.yaml());
        return MigrationPlan.parseCustom(path, decision.yaml(), check).withFieldComments(node.target);
    }
}
