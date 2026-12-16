package com.epam.aidial.provider.api;

import org.jspecify.annotations.Nullable;

/** The message starts with the name of the setting, {@link #fieldName()}. */
public final class ConfigException extends RuntimeException {

    /** Where the refused value was set. */
    public enum Source {
        ENVIRONMENT("env variable"),
        PLUGIN_SETTINGS("plugin settings");

        private final String label;

        Source(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private final String fieldName;
    private final @Nullable Source source;

    /** For a setting whose source is not known where it is refused. */
    public ConfigException(String fieldName, String message) {
        this(null, fieldName, message, null);
    }

    public ConfigException(Source source, String fieldName, String message) {
        this(source, fieldName, message, null);
    }

    public ConfigException(@Nullable Source source, String fieldName, String message, @Nullable Throwable cause) {
        super(message, cause);
        this.source = source;
        this.fieldName = fieldName;
    }

    public String fieldName() {
        return fieldName;
    }

    /** Null when not known. */
    public @Nullable Source source() {
        return source;
    }

    public String messageWithSource() {
        return source == null ? getMessage() : getMessage() + " (" + source.label() + ")";
    }
}
