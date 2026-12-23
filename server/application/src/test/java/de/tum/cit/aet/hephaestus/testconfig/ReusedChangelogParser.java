package de.tum.cit.aet.hephaestus.testconfig;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import liquibase.changelog.ChangeLogParameters;
import liquibase.exception.ChangeLogParseException;
import liquibase.parser.core.ParsedNode;
import liquibase.parser.core.ParsedNodeException;
import liquibase.parser.core.xml.XMLChangeLogSAXParser;
import liquibase.resource.ResourceAccessor;

/**
 * Reads each changelog file from XML once in a test JVM. Liquibase compiles its XML schema again for every file of the
 * chain, each time that a test opens the changelog, and most migration tests open it two or more times. The first read
 * of a file is Liquibase's own, with its validation; a later one copies that tree, and only while the bytes of the file
 * are the same. Everything after the XML is Liquibase's own every time: change sets, parameters, checksums and
 * preconditions.
 *
 * <p>{@code META-INF/services/liquibase.parser.ChangeLogParser} registers it for every test tier.
 */
public final class ReusedChangelogParser extends XMLChangeLogSAXParser {

    private static final ConcurrentMap<String, Read> READS = new ConcurrentHashMap<>();

    private record Read(ByteBuffer content, ParsedNode tree) {}

    @Override
    public int getPriority() {
        return super.getPriority() + 1;
    }

    @Override
    protected ParsedNode parseToNode(String file, ChangeLogParameters parameters, ResourceAccessor resources)
            throws ChangeLogParseException {
        try {
            var resource = resources.get(file);
            // Liquibase words the refusal of a missing file.
            if (!resource.exists()) return super.parseToNode(file, parameters, resources);
            ByteBuffer content;
            try (var input = resource.openInputStream()) {
                content = ByteBuffer.wrap(input.readAllBytes());
            }
            var read = READS.get(file);
            if (read == null || !read.content().equals(content)) {
                read = new Read(content, super.parseToNode(file, parameters, resources));
                READS.put(file, read);
            }
            // Liquibase expands parameters in the tree itself, so each caller gets its own.
            return copy(read.tree());
        } catch (IOException | ParsedNodeException exception) {
            throw new ChangeLogParseException("Failed to read " + file, exception);
        }
    }

    private static ParsedNode copy(ParsedNode node) throws ParsedNodeException {
        var copy = new ParsedNode(node.getNamespace(), node.getName());
        copy.setParsedNamespace(node.getParsedNamespace());
        copy.setValue(node.getValue());
        for (var child : node.getChildren()) copy.addChild(copy(child));
        return copy;
    }
}
