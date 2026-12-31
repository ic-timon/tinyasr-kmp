package io.github.ictimon.tinyasr.internal.events

/** Immutable append-only history chain. Snapshots keep a pointer, not a full copy.
 *  Iteration visits each chunk once, including when lazily rendering text.
 */
internal class UnitHistory private constructor(
    private val node: Node?,
    override val size: Int,
) : AbstractList<TimedUnit>() {
    private class Node(val previous: Node?, val units: List<TimedUnit>)
    fun append(units: List<TimedUnit>): UnitHistory {
        if (units.isEmpty()) return this
        require(units.size <= Int.MAX_VALUE - size)
        return UnitHistory(Node(node, units.toList()), size + units.size)
    }
    override fun get(index: Int): TimedUnit {
        if (index !in 0 until size) throw IndexOutOfBoundsException()
        var end = size
        var current = node
        while (current != null) {
            val start = end - current.units.size
            if (index >= start) return current.units[index - start]
            end = start
            current = current.previous
        }
        error("invalid history index")
    }
    override fun iterator(): Iterator<TimedUnit> {
        val chunks = ArrayList<List<TimedUnit>>()
        var current = node
        while (current != null) {
            chunks.add(current.units)
            current = current.previous
        }
        return sequence { for (i in chunks.indices.reversed()) yieldAll(chunks[i]) }.iterator()
    }
    // Shared among all partial snapshots with unchanged confirmed history.
    // Only materialize when a consumer asks for text.
    val rendered: String by lazy {
        buildString {
            var first = true
            for (unit in this@UnitHistory) {
                if (!first && !unit.joinPrevious) append(' ')
                append(unit.text)
                first = false
            }
        }
    }
    companion object { val Empty = UnitHistory(null, 0) }
}

internal enum class RecognitionCompletion { SPEECH, NO_SPEECH }

internal class RecognitionSnapshot(
    val revision: Long,
    val confirmed: UnitHistory,
    val draft: UnitHistory,
    val endOfUtterances: List<Eou>,
    val completion: RecognitionCompletion?,
) {
    // Do not render or copy the entire history on every partial event.
    // A consumer asking for text pays the cost of that requested snapshot.
    val text: String by lazy {
        when {
            confirmed.isEmpty() -> draft.rendered
            draft.isEmpty() -> confirmed.rendered
            draft.first().joinPrevious -> confirmed.rendered + draft.rendered
            else -> confirmed.rendered + " " + draft.rendered
        }
    }
}

/** Single-owner reducer. Transport/lifecycle/Flow backpressure belong to #9+.
 *  Each native return yields at most EventLimits.events revisions, no retained queue.
 */
internal class RecognitionReducer(private val parser: NativeEventParser = NativeEventParser()) {
    private var confirmed = UnitHistory.Empty
    private var draft = UnitHistory.Empty
    private var revision = 0L
    private var ended = false

    fun accept(raw: String): List<RecognitionSnapshot> {
        check(!ended) { "recognition ended" }
        return acceptEvents(parser.parse(raw))
    }

    fun acceptEvents(events: List<NativeEvent>): List<RecognitionSnapshot> {
        check(!ended) { "recognition ended" }
        return events.map { event ->
            when (event) {
                is NativeEvent.Commit -> {
                    confirmed = confirmed.append(event.units)
                    draft = UnitHistory.Empty
                }
                is NativeEvent.Replace -> {
                    confirmed = UnitHistory.Empty.append(event.units)
                    draft = UnitHistory.Empty
                }
                is NativeEvent.Partial -> draft = UnitHistory.Empty.append(event.open).append(event.tail)
                is NativeEvent.End -> Unit
            }
            emit(if (event is NativeEvent.End) listOf(event.notification) else emptyList())
        }
    }

    /** Only call after the caller confirms normal native finish and drain. */
    fun finish(completion: RecognitionCompletion): RecognitionSnapshot {
        check(!ended) { "recognition ended" }
        check(completion != RecognitionCompletion.NO_SPEECH || confirmed.isEmpty()) {
            "no-speech completion contradicts confirmed speech"
        }
        ended = true
        draft = UnitHistory.Empty
        return emit(completion = completion)
    }

    /** Cancel/failure never emits successful completion. */
    fun abort() {
        ended = true
    }

    private fun emit(eou: List<Eou> = emptyList(), completion: RecognitionCompletion? = null): RecognitionSnapshot {
        check(revision < Long.MAX_VALUE)
        return RecognitionSnapshot(++revision, confirmed, draft, eou, completion)
    }
}
