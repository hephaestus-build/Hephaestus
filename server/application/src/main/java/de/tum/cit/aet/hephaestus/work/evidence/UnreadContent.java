package de.tum.cit.aet.hephaestus.work.evidence;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Content that a capture counts but does not read, because it is no text: a picture, a video, an embedded page or a
 * widget. Each constant is the limitation code that a capture names for it.
 *
 * <p>A review reads the text of the work and the relations that its text and connectors state. Content of these kinds
 * cannot change what that text says, so a claim that something is absent from the text stays true, provided that it
 * names these kinds as its limit. Content that can draw a relation between texts, such as a drawn arrow, is no
 * unread content: it stays a limitation that no claim of absence can bound.
 */
public enum UnreadContent {
    IMAGE("image", "image|picture|photo"),
    MEDIA("video", "video|gif|animation"),
    EMBED("embed", "embed|embedded|link preview"),
    WIDGET("widget", "widget");

    private final String word;

    /** The whole words, singular or plural, of which one names this kind in a reader's text. */
    private final Pattern named;

    UnreadContent(String word, String words) {
        this.word = word;
        this.named = Pattern.compile("\\b(?:" + words + ")s?\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public static Optional<UnreadContent> of(String code) {
        for (var kind : values()) if (kind.name().equals(code)) return Optional.of(kind);
        return Optional.empty();
    }

    /** The word that names this kind in a message. */
    public String word() {
        return word;
    }

    /** Whether {@code text} names this kind by one of its words, in any case. */
    public boolean namedIn(String text) {
        return named.matcher(text).find();
    }
}
