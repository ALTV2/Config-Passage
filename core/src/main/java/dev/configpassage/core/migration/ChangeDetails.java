package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.matching.IdentityFields;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import dev.configpassage.core.yaml.YamlLayout;
import java.util.IdentityHashMap;
import java.util.Map;
import org.snakeyaml.engine.v2.nodes.Tag;

/** Готовит имя и фрагмент узла для списка решений. */
final class ChangeDetails {
    private final Map<Node, String> itemLabels = new IdentityHashMap<>();

    /** Печатает новое поле или элемент списка. В многострочном литерале показывает исходный текст значения. */
    Change describe(ComparedNode node, Runnable check) {
        if (node.isRemoval()) {
            String current = YamlLayout.fragment(node.target, check);
            return new Change(node.path, node.referencePath(), displayPath(node, current), null, current, false);
        }
        String reference = YamlLayout.fragment(node.reference, check);
        MigrationPlan.Fragment fragment = fragment(node, node.reference, check);
        return new Change(node.path, node.referencePath(), displayPath(node, reference), reference, fragment.text(), fragment.literal());
    }

    /** Печатает выбранное значение в контексте поля или элемента того же списка, что и эталон. */
    static MigrationPlan.Fragment fragment(ComparedNode node, Node value, Runnable check) {
        if (value.isLiteralString()) return new MigrationPlan.Fragment(value.value, true);
        Node parent = node.isEmbeddedRoot() || node.parent == null ? null : node.parent.reference;
        return new MigrationPlan.Fragment(YamlLayout.snippet(parent, value, node.referenceIndex, check), false);
    }

    /** Добавляет подписи после индексов изнутри наружу, поэтому экранированные ключи и вложенные списки однозначны. */
    private String displayPath(ComparedNode node, String reference) {
        StringBuilder path = new StringBuilder(node.path);

        for (ComparedNode part = node; part.parent != null; part = part.parent) {
            Node value = part.target == null ? part.reference : part.target;
            ComparedNode entry = part.isEmbeddedRoot() ? part.parent : part;
            if (entry.parent != null && entry.key == null && value.kind == Kind.MAP)
                path.insert(part.path.length(), itemLabels.computeIfAbsent(value, ChangeDetails::itemLabel));
        }

        boolean showCurrent = node.isRemoval() && node.target.kind != Kind.MAP && shortText(reference);
        if (showCurrent || node.isAddition() && node.isListItem() && shortListValue(node, reference)) {
            path.append(" · ").append(reference);
        }
        return path.toString();
    }

    /** Дополняет индексы именем короткого шага или новой группы скаляров. Многострочный текст остаётся в diff. */
    private static boolean shortListValue(ComparedNode node, String reference) {
        if (!shortText(reference)) return false;
        Node item = node.reference;
        if (item.kind == Kind.SCALAR) return node.nestedListAddition() && shortText(item.value);
        return item.kind == Kind.LIST && item.children().stream()
                .allMatch(child -> child.kind == Kind.SCALAR && shortText(child.value));
    }

    /** {@return помещается ли значение в одну короткую строку без управляющих символов и разделителей строк} */
    private static boolean shortText(String text) {
        return text.length() <= 80 && text.chars().noneMatch(ch -> Character.isISOControl(ch)
                || ch == 0x2028 || ch == 0x2029);
    }

    /** Подбирает короткую однострочную подпись по полям самой записи, затем по её metadata. */
    private static String itemLabel(Node item) {
        Map<String, YamlKeys.Entry> fields = YamlKeys.entries(item);
        String label = fieldLabel(fields, "");
        if (!label.isEmpty()) return label;

        YamlKeys.Entry metadata = fields.get("metadata");
        return metadata == null ? "" : fieldLabel(YamlKeys.entries(metadata.value()), "metadata.");
    }

    /** Возвращает первую короткую подпись по известному порядку идентификаторов или пустую строку. */
    private static String fieldLabel(Map<String, YamlKeys.Entry> fields, String prefix) {
        for (String key : IdentityFields.NAMES) {
            YamlKeys.Entry field = fields.get(key);
            if (field == null) continue;
            Node scalar = field.value();
            if (!IdentityFields.usable(scalar) || scalar.value.length() > 80
                    || scalar.value.chars().anyMatch(Character::isISOControl)) continue;
            String label = Tag.STR.getValue().equals(scalar.tag)
                    ? "\"" + scalar.value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" : scalar.value;
            return " (" + prefix + key + "=" + label + ")";
        }

        return "";
    }
}
