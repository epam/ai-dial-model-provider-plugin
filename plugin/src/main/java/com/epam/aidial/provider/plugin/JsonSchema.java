package com.epam.aidial.provider.plugin;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.victools.jsonschema.generator.Option;
import com.github.victools.jsonschema.generator.OptionPreset;
import com.github.victools.jsonschema.generator.SchemaGenerator;
import com.github.victools.jsonschema.generator.SchemaGeneratorConfigBuilder;
import com.github.victools.jsonschema.generator.SchemaVersion;
import com.github.victools.jsonschema.module.jackson.JacksonModule;
import com.github.victools.jsonschema.module.jackson.JacksonOption;

final class JsonSchema {

    private JsonSchema() {}

    static ObjectNode of(Class<?> clazz) {
        var config = new SchemaGeneratorConfigBuilder(SchemaVersion.DRAFT_7, OptionPreset.PLAIN_JSON)
                .with(new JacksonModule(
                        JacksonOption.RESPECT_JSONPROPERTY_REQUIRED,
                        JacksonOption.FLATTENED_ENUMS_FROM_JSONPROPERTY,
                        JacksonOption.RESPECT_JSONPROPERTY_ORDER))
                .with(Option.INLINE_ALL_SCHEMAS)
                .with(Option.MAP_VALUES_AS_ADDITIONAL_PROPERTIES)
                .with(Option.FORBIDDEN_ADDITIONAL_PROPERTIES_BY_DEFAULT);
        ObjectNode schema = new SchemaGenerator(config.build()).generateSchema(clazz);
        if (schema.has("anyOf")) {
            // An anyOf schema with the top-level additionalProperties=false rejects any JSON.
            // We need to remove the property to make it work.
            // {
            //   "anyOf": [
            //     { "type": "object", "properties": {"foo": {"type": "integer"}}, "additionalProperties": false },
            //     { "type": "object", "properties": {"bar": {"type": "string"}}, "additionalProperties": false }
            //   ],
            //   "additionalProperties": false
            // }
            schema.remove("additionalProperties");
        }
        return schema;
    }
}
