package de.tiregelwerk.validate

import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SchemaRegistryConfig
import com.networknt.schema.SpecificationVersion
import com.networknt.schema.path.PathType

/** JSON Schema 2020-12; Fundstellen als JSONPath (`$.befunde[0].status`), wie in allen Meldungen des Validators. */
internal fun schemaRegistry(): SchemaRegistry =
    SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12) {
        it.schemaRegistryConfig(SchemaRegistryConfig.builder().pathType(PathType.JSON_PATH).build())
    }
