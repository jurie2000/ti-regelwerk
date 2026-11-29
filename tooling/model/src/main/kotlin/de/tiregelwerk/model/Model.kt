package de.tiregelwerk.model

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import java.time.LocalDate

enum class Status {
    @JsonProperty("bestätigt")
    BESTAETIGT,

    @JsonProperty("plausibel")
    PLAUSIBEL,

    @JsonProperty("offen")
    OFFEN,

    @JsonProperty("entfallen")
    ENTFALLEN,
}

enum class ChangeType {
    @JsonProperty("neu")
    NEU,

    @JsonProperty("spec")
    SPEC,

    @JsonProperty("korrektur")
    KORREKTUR,
}

enum class ComponentKind {
    @JsonProperty("device")
    DEVICE,

    @JsonProperty("card")
    CARD,

    @JsonProperty("service")
    SERVICE,

    @JsonProperty("network")
    NETWORK,

    @JsonProperty("software")
    SOFTWARE,
}

enum class RuleKind {
    @JsonProperty("constraint")
    CONSTRAINT,

    @JsonProperty("exclusion")
    EXCLUSION,
}

data class LastChange(
    val type: ChangeType,
    val date: LocalDate,
    val note: String? = null,
)

data class Meta(
    val version: String,
    val date: LocalDate,
    val archiveAfterMonths: Int = 24,
)

data class Deadline(
    val what: String,
    val date: LocalDate,
)

/** Gemeinsame Felder aller Eintragsarten (5.1). */
sealed interface Entry {
    val id: String
    val revision: Int
    val lastChange: LastChange
}

data class Source(
    override val id: String,
    val factPrefix: String,
    val title: String,
    val url: String,
    val version: String,
    val retrieved: LocalDate,
    val sha256: String,
    val deadlines: List<Deadline> = emptyList(),
    override val revision: Int,
    override val lastChange: LastChange,
) : Entry

/** Genaue Fundstelle eines Fakts in der Quelle (Konzept 001, 6.4). Alle Felder optional; `section` gleicht dem des Fakts. */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class Locator(
    val section: String? = null,
    val page: Int? = null,
    val anchor: String? = null,
    val requirement: String? = null,
    val keyword: String? = null,
    val link: String? = null,
)

data class Fact(
    override val id: String,
    val source: String,
    val section: String,
    val statement: String,
    val status: Status? = null,
    override val revision: Int,
    override val lastChange: LastChange,
    @JsonInclude(JsonInclude.Include.NON_NULL) val locator: Locator? = null,
) : Entry

/** Früherer Stand eines Modell-Eintrags (5.4): nur geänderte Felder plus Gültigkeit, basedOn, status. */
data class PreviousState(
    val validFrom: LocalDate,
    val validUntil: LocalDate,
    val basedOn: List<String>,
    val status: Status,
    val name: String? = null,
    val summary: String? = null,
    val description: String? = null,
    val aliases: List<String>? = null,
    val protocol: String? = null,
)

/** Wirksamer Stand eines Modell-Eintrags zu einem Stichtag. */
data class EntryState(
    val validFrom: LocalDate,
    val validUntil: LocalDate?,
    val status: Status,
    val basedOn: List<String>,
    val name: String?,
    val summary: String,
    val description: String?,
    val aliases: List<String>,
    val protocol: String?,
)

/** Modell-Eintrag mit Gültigkeit und optionalen früheren Ständen. */
sealed interface ModelEntry : Entry {
    val name: String?
    val summary: String
    val description: String?
    val aliases: List<String>
    val protocol: String?
    val basedOn: List<String>
    val status: Status
    val validFrom: LocalDate
    val validUntil: LocalDate?
    val previous: List<PreviousState>

    /** Stand zum Datum [date]; `null`, wenn der Eintrag dann nicht galt. */
    fun stateAt(date: LocalDate): EntryState? {
        val current = EntryState(validFrom, validUntil, status, basedOn, name, summary, description, aliases, protocol)
        if (current.covers(date)) return current
        val old = previous.firstOrNull { date >= it.validFrom && date <= it.validUntil } ?: return null
        return EntryState(
            validFrom = old.validFrom,
            validUntil = old.validUntil,
            status = old.status,
            basedOn = old.basedOn,
            name = old.name ?: name,
            summary = old.summary ?: summary,
            description = old.description ?: description,
            aliases = old.aliases ?: aliases,
            protocol = old.protocol ?: protocol,
        )
    }

    private fun EntryState.covers(date: LocalDate) = date >= validFrom && (validUntil == null || date <= validUntil)
}

data class Component(
    override val id: String,
    override val name: String,
    val kind: ComponentKind,
    override val summary: String,
    override val description: String? = null,
    override val aliases: List<String> = emptyList(),
    override val basedOn: List<String>,
    override val status: Status,
    override val validFrom: LocalDate,
    override val validUntil: LocalDate? = null,
    override val revision: Int,
    override val lastChange: LastChange,
    override val previous: List<PreviousState> = emptyList(),
) : ModelEntry {
    override val protocol: String? get() = null
}

data class Endpoint(
    val component: String,
)

data class Connection(
    override val id: String,
    val a: Endpoint,
    val b: Endpoint,
    override val protocol: String,
    override val summary: String,
    override val description: String? = null,
    override val basedOn: List<String>,
    override val status: Status,
    override val validFrom: LocalDate,
    override val validUntil: LocalDate? = null,
    override val revision: Int,
    override val lastChange: LastChange,
    override val previous: List<PreviousState> = emptyList(),
) : ModelEntry {
    override val name: String? get() = null
    override val aliases: List<String> get() = emptyList()
}

data class FlowStep(
    val n: Int,
    val from: String,
    val to: String,
    val via: String,
    val message: String,
    val basedOn: List<String>,
)

data class Flow(
    override val id: String,
    override val name: String,
    override val summary: String,
    override val description: String? = null,
    val steps: List<FlowStep>,
    override val basedOn: List<String>,
    override val status: Status,
    override val validFrom: LocalDate,
    override val validUntil: LocalDate? = null,
    override val revision: Int,
    override val lastChange: LastChange,
    override val previous: List<PreviousState> = emptyList(),
) : ModelEntry {
    override val aliases: List<String> get() = emptyList()
    override val protocol: String? get() = null
}

data class Rule(
    override val id: String,
    val kind: RuleKind,
    override val summary: String,
    override val description: String? = null,
    val subjects: List<String>,
    override val basedOn: List<String>,
    override val status: Status,
    override val validFrom: LocalDate,
    override val validUntil: LocalDate? = null,
    override val revision: Int,
    override val lastChange: LastChange,
    override val previous: List<PreviousState> = emptyList(),
) : ModelEntry {
    override val name: String? get() = null
    override val aliases: List<String> get() = emptyList()
    override val protocol: String? get() = null
}

/** Alle Einträge eines Verzeichnisbaums (`data/` oder `archive/`). */
data class Catalog(
    val meta: Meta? = null,
    val sources: List<Source> = emptyList(),
    val facts: List<Fact> = emptyList(),
    val components: List<Component> = emptyList(),
    val connections: List<Connection> = emptyList(),
    val flows: List<Flow> = emptyList(),
    val rules: List<Rule> = emptyList(),
) {
    val modelEntries: List<ModelEntry> get() = components + connections + flows + rules
}

/** `data/` und `archive/` getrennt geladen (5.5). */
data class Repository(
    val data: Catalog,
    val archive: Catalog,
)
