package com.example.durakhelper

/**
 * Core rules for a standard 36-card Durak deck.
 * Card IDs are stable strings such as "6S" (six of spades) and "AD" (ace of diamonds).
 */
enum class Suit(val symbol: String) {
    SPADES("♠"), HEARTS("♥"), DIAMONDS("♦"), CLUBS("♣")
}

enum class Rank(val label: String, val strength: Int) {
    SIX("6", 6), SEVEN("7", 7), EIGHT("8", 8), NINE("9", 9),
    TEN("10", 10), JACK("J", 11), QUEEN("Q", 12), KING("K", 13), ACE("A", 14)
}

data class PlayingCard(val rank: Rank, val suit: Suit) {
    val id: String get() = rank.name + suit.name
    override fun toString(): String = rank.label + suit.symbol
}

data class CardCountSnapshot(
    val totalCards: Int,
    val unseenCards: Int,
    val unseenTrumpCards: Int,
    val unseenBySuit: Map<Suit, Int>,
    val unseenByRank: Map<Rank, Int>
)

class CardEngine {
    private val deck: Set<PlayingCard> = Suit.values().flatMap { suit ->
        Rank.values().map { rank -> PlayingCard(rank, suit) }
    }.toSet()

    private val seen = linkedSetOf<PlayingCard>()
    private var trumpSuit: Suit? = null

    @Synchronized
    fun setTrump(suit: Suit?) {
        trumpSuit = suit
    }

    /** Mark a card as publicly seen. Returns false for a duplicate or invalid card. */
    @Synchronized
    fun markSeen(card: PlayingCard): Boolean {
        if (card !in deck) return false
        return seen.add(card)
    }

    @Synchronized
    fun markSeen(cards: Iterable<PlayingCard>) {
        cards.forEach { if (it in deck) seen.add(it) }
    }

    @Synchronized
    fun reset() {
        seen.clear()
        trumpSuit = null
    }

    @Synchronized
    fun isSeen(card: PlayingCard): Boolean = card in seen

    @Synchronized
    fun unseenCards(): Set<PlayingCard> = deck - seen

    @Synchronized
    fun snapshot(): CardCountSnapshot {
        val unseen = deck - seen
        return CardCountSnapshot(
            totalCards = deck.size,
            unseenCards = unseen.size,
            unseenTrumpCards = unseen.count { it.suit == trumpSuit },
            unseenBySuit = Suit.values().associateWith { suit -> unseen.count { it.suit == suit } },
            unseenByRank = Rank.values().associateWith { rank -> unseen.count { it.rank == rank } }
        )
    }

    /**
     * Probability that at least one card of [suit] remains in a random hand
     * of [handSize], assuming all unseen cards are equally likely.
     */
    @Synchronized
    fun probabilitySuitInHand(suit: Suit, handSize: Int): Double {
        val unseen = deck - seen
        if (handSize <= 0 || unseen.isEmpty()) return 0.0
        val n = unseen.size
        val k = unseen.count { it.suit == suit }
        val draws = handSize.coerceAtMost(n)
        if (k == 0) return 0.0
        if (n - k < draws) return 1.0
        var noSuit = 1.0
        for (i in 0 until draws) {
            noSuit *= (n - k - i).toDouble() / (n - i).toDouble()
        }
        return (1.0 - noSuit).coerceIn(0.0, 1.0)
    }

    /** Probability that a random hand contains at least one unseen trump. */
    @Synchronized
    fun probabilityTrumpInHand(handSize: Int): Double {
        val suit = trumpSuit ?: return 0.0
        return probabilitySuitInHand(suit, handSize)
    }

    companion object {
        fun parse(rankText: String, suitText: String): PlayingCard? {
            val rank = when (rankText.trim().uppercase()) {
                "6" -> Rank.SIX
                "7" -> Rank.SEVEN
                "8" -> Rank.EIGHT
                "9" -> Rank.NINE
                "10" -> Rank.TEN
                "J", "В" -> Rank.JACK
                "Q", "Д" -> Rank.QUEEN
                "K", "К" -> Rank.KING
                "A", "Т" -> Rank.ACE
                else -> return null
            }
            val suit = when (suitText.trim().uppercase()) {
                "♠", "S", "SPADES", "ПИКИ" -> Suit.SPADES
                "♥", "H", "HEARTS", "ЧЕРВИ" -> Suit.HEARTS
                "♦", "D", "DIAMONDS", "БУБНЫ" -> Suit.DIAMONDS
                "♣", "C", "CLUBS", "ТРЕФЫ", "КРЕСТИ" -> Suit.CLUBS
                else -> return null
            }
            return PlayingCard(rank, suit)
        }
    }
}
