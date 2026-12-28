package com.offlinewardrobe.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Body of the future `POST /suggest`. Holds tags only: no photos, names, ids or dates. */
@Serializable
data class SuggestRequest(
    val schemaVersion: Int = 1,
    val occasion: String? = null,
    val maxResults: Int = 5,
    val items: List<SuggestItem>,
)

@Serializable
data class SuggestItem(
    /** Made up for this one request, e.g. "top-2". Means nothing outside it. */
    val ref: String,
    val slot: Slot,
    val colour: String? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
data class SuggestResponse(val schemaVersion: Int = 1, val suggestions: List<SuggestedOutfit> = emptyList())

@Serializable
data class SuggestedOutfit(val refs: List<String>, val note: String = "")

/** Which facts the owner agreed to include. */
data class SharedFields(val colours: Boolean = true, val tags: Boolean = true, val occasion: Boolean = true)

/** A request plus the private map from its throwaway refs back to garments. The map never leaves the phone. */
class PreparedSuggest(val request: SuggestRequest, private val garments: Map<String, Garment>) {
    /** Exactly what the consent screen shows and exactly what would be sent. */
    val payload: String = StylingJson.encodeToString(SuggestRequest.serializer(), request)

    /** Turns an answer into combinations. Unknown refs and incomplete outfits are dropped; notes are plain text. */
    fun resolve(response: SuggestResponse): List<Pair<Combination, String>> =
        response.suggestions.take(request.maxResults).mapNotNull { s ->
            val pieces = s.refs.map { garments[it] ?: return@mapNotNull null }
            val bySlot = pieces.associateBy { it.slot }
            val complete = Slot.FOOTWEAR in bySlot &&
                (Slot.FULL_BODY in bySlot || (Slot.TOP in bySlot && Slot.BOTTOM in bySlot))
            if (!complete || bySlot.size != pieces.size) return@mapNotNull null
            Combination(bySlot) to Text.cleanName(s.note, "")
        }.distinctBy { it.first.key }

    companion object {
        fun from(pool: WardrobePool, occasion: String?, fields: SharedFields, maxResults: Int = 5): PreparedSuggest {
            val refs = LinkedHashMap<String, Garment>()
            for (slot in listOf(Slot.TOP, Slot.BOTTOM, Slot.FOOTWEAR, Slot.FULL_BODY)) {
                pool[slot].forEachIndexed { i, g -> refs["${slot.name.lowercase()}-${i + 1}"] = g }
            }
            val items = refs.map { (ref, g) ->
                SuggestItem(
                    ref, g.slot,
                    colour = g.colourKey.takeIf { fields.colours },
                    // Free-text tags can be personal, so only the built-in occasion words are offered.
                    tags = if (fields.tags) g.tags.filter { it in Text.occasions } else emptyList(),
                )
            }
            return PreparedSuggest(SuggestRequest(occasion = occasion.takeIf { fields.occasion }, maxResults = maxResults, items = items), refs)
        }
    }
}

val StylingJson = Json { prettyPrint = true; encodeDefaults = true; explicitNulls = false; ignoreUnknownKeys = true }

/**
 * Proof that the owner saw a payload and agreed to it. The services below only accept this type,
 * so code that skips the consent screen does not compile.
 */
class ApprovedTransfer private constructor(val payload: String) {
    companion object {
        /** Call from the consent screen's own button, with the text that was on screen. */
        fun byOwner(prepared: PreparedSuggest, shown: String): ApprovedTransfer {
            require(shown == prepared.payload) { "The approved text is not what would be sent" }
            return ApprovedTransfer(shown)
        }
    }
}

/** Photos the owner agreed to share for one simulated picture. */
class ApprovedPhotos private constructor(val photos: List<Photo>) {
    data class Photo(val slot: Slot, val cropFile: String)

    companion object {
        /** Call from the consent screen's own button, with the photos that were on screen. */
        fun byOwner(shown: List<Garment>): ApprovedPhotos = ApprovedPhotos(shown.map { Photo(it.slot, it.cropFile) })
    }
}

/** A made-up picture of an outfit. [T] is the platform's image type. */
interface PhotoPreviewService<T> {
    val name: String
    val remote: Boolean
    suspend fun preview(approved: ApprovedPhotos): Result<T>
}

sealed interface StylingResult {
    data class Success(val response: SuggestResponse) : StylingResult
    data class Unavailable(val reason: String) : StylingResult
}

/** Online styling. A real client would post [ApprovedTransfer.payload] to a backend that holds any provider key. */
interface StylingService {
    val name: String
    val remote: Boolean
    suspend fun suggest(approved: ApprovedTransfer): StylingResult
}

/** Counts calls so cost claims are measured. */
class CallLedger {
    data class Counts(val external: Int = 0, val simulated: Int = 0)

    @Volatile var counts = Counts()
        private set

    @Synchronized
    fun record(remote: Boolean) {
        counts = if (remote) counts.copy(external = counts.external + 1) else counts.copy(simulated = counts.simulated + 1)
    }
}

/** Stands in for the backend. Runs on the phone, opens no connection, costs nothing. */
class LocalFakeStylingService(
    private val ledger: CallLedger,
    var mode: Mode = Mode.ANSWER,
) : StylingService {
    enum class Mode(val label: String) { ANSWER("Answers"), OFFLINE("No network"), BAD_ANSWER("Unusable answer") }

    override val name = "Simulated stylist (on this phone)"
    override val remote = false

    override suspend fun suggest(approved: ApprovedTransfer): StylingResult {
        ledger.record(remote)
        return when (mode) {
            Mode.OFFLINE -> StylingResult.Unavailable("No network connection. Your wardrobe has not changed.")
            Mode.BAD_ANSWER -> StylingResult.Success(SuggestResponse(suggestions = listOf(SuggestedOutfit(listOf("top-999", "bottom-1"), "Unknown item"))))
            Mode.ANSWER -> StylingResult.Success(answer(StylingJson.decodeFromString(SuggestRequest.serializer(), approved.payload)))
        }
    }

    /** Works from the payload alone, as a server would. */
    private fun answer(request: SuggestRequest): SuggestResponse {
        val garments = request.items.map { item ->
            val colour = item.colour?.let(NamedColour::of) ?: NamedColour.GREY
            Garment(
                item.ref, item.ref, "", item.slot, "", "", CropRect.FULL, false,
                colour.key, colour.hex, true, item.tags, false, 0, 0,
            )
        }
        val pool = WardrobePool.of(garments, emptySet())
        val context = RankContext(occasion = request.occasion)
        val ranked = RulesEngine.rank(CombinationEngine.base(pool) + CombinationEngine.fullOutfits(pool), context)
        // Spread the answers over different shirts, as a stylist would.
        val picks = ranked.distinctBy { (it.combination.pieces[Slot.TOP] ?: it.combination.pieces[Slot.FULL_BODY])?.id }
        return SuggestResponse(
            suggestions = picks.take(request.maxResults).map { r ->
                SuggestedOutfit(r.combination.garments.map { it.id }, "Simulated: " + (r.reasons.firstOrNull()?.text ?: "Balanced mix"))
            },
        )
    }
}
