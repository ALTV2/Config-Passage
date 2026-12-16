package dev.configpassage.core.yaml;

import dev.configpassage.core.yaml.YamlDocument.Node;
import java.util.HashSet;
import java.util.Set;
import org.snakeyaml.engine.v2.comments.CommentType;
import org.snakeyaml.engine.v2.events.CommentEvent;

/** Сохраняет положение пояснений при печати YAML. */
final class YamlComments {
    /** {@return то же пояснение с прежними координатами и новым положением относительно строки} */
    static CommentEvent withType(CommentEvent comment, CommentType type) {
        return new CommentEvent(type, comment.getValue(), comment.getStartMark(), comment.getEndMark());
    }

    /** {@return коллекции, которым нужна блочная запись для литеральных строк или комментариев в поддереве} */
    static Set<Node> blockCollections(Node root) {
        Set<Node> blockCollections = new HashSet<>();

        for (Node node : YamlTree.nodes(root).reversed()) {
            boolean needsBlock = node.children.stream().anyMatch(child ->
                    child.isLiteralString() || !child.before.isEmpty() || child.inline != null || blockCollections.contains(child));
            if (!node.footer.isEmpty() || needsBlock) blockCollections.add(node);
        }

        return blockCollections;
    }

    /** Правила переноса и оформления комментариев общие для всех документов. */
    private YamlComments() {}
}
