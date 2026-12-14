package com.carlyrics.car

/** Vocal cues for the 245.134 s album mix. All timestamps in milliseconds. */
internal object TitaniumScore {
    const val WHITE = 0xFFF4F6FF.toInt()
    const val ICE = 0xFF93D7FF.toInt()
    private const val SUN = 0xFFFFCC87.toInt()
    private const val FIRE = 0xFFFF8966.toInt()
    private const val VIOLET = 0xFFCBBAFF.toInt()
    private const val ROSE = 0xFFFF9EAF.toInt()

    // On held notes, the edge lingers on the vowel until the next syllable.
    data class Mark(val letters: Int, val offset: Int)
    data class Word(
        val text: String, val start: Int, val end: Int,
        val color: Int = WHITE, val glow: Boolean = false, val marks: List<Mark> = emptyList()
    ) {
        // Returns a fractional character index. The painter converts this to a
        // distance using the font advances, without drawing separate glyphs.
        fun cursor(time: Int): Float {
            if (time <= start) return 0f
            if (time >= end) return text.length.toFloat()
            var from = 0
            var at = start
            for (mark in marks) {
                val next = start + mark.offset
                if (time < next) return from + (mark.letters - from) * (time - at).toFloat() / (next - at)
                from = mark.letters
                at = next
            }
            return from + (text.length - from) * (time - at).toFloat() / (end - at)
        }
    }

    data class Line(val words: List<Word>, val pan: IntRange? = null) {
        val start = words.first().start
        val end = words.last().end
    }

    private fun MutableList<Line>.line(vararg words: Word, pan: IntRange? = null) {
        add(Line(words.toList(), pan))
    }

    private fun MutableList<Line>.buildUp(t: Int) {
        line(Word("I’m", t, t + 280),
            Word("BULLETPROOF", t + 280, t + 1810, ICE, true,
                listOf(Mark(3, 195), Mark(6, 390), Mark(9, 845), Mark(10, 1260))))
        line(Word("Nothing", t + 1950, t + 2530), Word("to", t + 2530, t + 2740),
            Word("lose", t + 2740, t + 3860, VIOLET, marks = listOf(Mark(2, 350))))
        fire(t + 3960)
        line(Word("Ricochet,", t + 7810, t + 9630, ICE, marks = listOf(Mark(2, 235), Mark(4, 490))),
            Word("you", t + 9700, t + 9980), Word("take", t + 9980, t + 10260),
            Word("your", t + 10260, t + 10540), Word("aim", t + 10540, t + 11490, SUN),
            pan = t + 8780..t + 10540)
        fire(t + 11580)
    }

    private fun MutableList<Line>.fire(t: Int) {
        line(Word("FIRE", t, t + 525, FIRE, true), Word("away,", t + 525, t + 1830,
                marks = listOf(Mark(1, 190), Mark(3, 630), Mark(4, 1180))),
            Word("FIRE", t + 1905, t + 2430, FIRE, true), Word("away", t + 2430, t + 3690,
                marks = listOf(Mark(1, 200), Mark(3, 630))),
            pan = t + 480..t + 2880)
    }

    private fun MutableList<Line>.refrain(t: Int, hold: Int = 3310) {
        line(Word("I", t, t + 260), Word("am", t + 260, t + 600),
            Word("TITANIUM", t + 600, t + hold, ICE, true,
                listOf(Mark(2, 355), Mark(4, 1050), Mark(6, 1820), Mark(7, 2170))))
    }

    private fun MutableList<Line>.chorus(t: Int, drop: Boolean = false) {
        line(Word("You", t, t + 180), Word("shoot", t + 180, t + 498, FIRE),
            Word("me", t + 498, t + 680), Word("down", t + 680, t + 1700, ICE,
                marks = listOf(Mark(2, 320), Mark(3, 685))))
        line(Word("But", t + 1830, t + 2100), Word("I", t + 2100, t + 2220),
            Word("won’t", t + 2220, t + 2650, ICE), Word("FALL", t + 2650, t + 3680, VIOLET, true,
                listOf(Mark(2, 360), Mark(3, 670))))
        // The vocal cuts off on the drop. The alternating hook rings out longer.
        refrain(t + 3870, if (drop) 3030 else 3310)
    }

    val lines: List<Line> = buildList {
        line(Word("You", 16450, 16700), Word("shout", 16700, 17020, SUN, true),
            Word("it", 17020, 17190), Word("out", 17190, 18440, SUN))
        line(Word("But", 18990, 19220), Word("I", 19220, 19510), Word("can’t", 19510, 20200),
            Word("hear", 20200, 20870, VIOLET), Word("a", 20870, 21020),
            Word("word", 21020, 21530), Word("you", 21530, 21860), Word("say", 21860, 23070, ICE),
            pan = 19450..21900)
        line(Word("I’m", 24020, 24230), Word("talking", 24230, 24790), Word("LOUD", 24790, 25960, SUN, true))
        line(Word("Not", 26070, 26300), Word("saying", 26300, 26750), Word("much", 26750, 27870, VIOLET))
        line(Word("I’m", 31630, 31900), Word("criticized", 31900, 34210, SUN,
            marks = listOf(Mark(4, 300), Mark(5, 530), Mark(8, 1590))))
        line(Word("But", 34250, 34560), Word("all", 34560, 34990), Word("your", 34990, 35420),
            Word("bullets", 35420, 36310), Word("ricochet", 36310, 37990, ICE, true,
                listOf(Mark(2, 260), Mark(4, 560))), pan = 34620..36480)
        line(Word("Shoot", 39320, 39800, FIRE), Word("me", 39800, 40060), Word("down", 40060, 41140, ICE))
        line(Word("But", 41320, 41600), Word("I", 41600, 41800), Word("get", 41800, 42110),
            Word("up", 42110, 42800, SUN, true))

        buildUp(46760)
        chorus(62250)
        chorus(69869, drop = true)

        line(Word("Cut", 92860, 93200, FIRE), Word("me", 93200, 93420), Word("down", 93420, 94800, ICE))
        line(Word("But", 95140, 95380), Word("it’s", 95380, 95600), Word("you", 95600, 96100, SUN),
            Word("who’ll", 96100, 96430), Word("have", 96430, 96900), Word("further", 96900, 97810),
            Word("to", 97810, 98140), Word("FALL", 98140, 99320, VIOLET, true), pan = 95420..98170)
        line(Word("Ghost", 100610, 101030, VIOLET), Word("town", 101030, 102130))
        line(Word("Haunted", 102500, 103110, VIOLET), Word("love", 103110, 104160, ROSE, true))
        line(Word("Raise", 108100, 108460), Word("your", 108460, 108860),
            Word("VOICE", 108860, 110450, SUN, true))
        line(Word("Sticks", 110800, 111410), Word("and", 111410, 111650), Word("stones", 111650, 112300, ICE))
        line(Word("May", 112300, 112700), Word("BREAK", 112700, 113110, FIRE, true),
            Word("my", 113110, 113350), Word("bones", 113350, 115030))
        line(Word("Talking", 115620, 116240), Word("LOUD", 116240, 117400, SUN, true))
        line(Word("Not", 117500, 117740), Word("saying", 117740, 118220), Word("much", 118220, 119340, VIOLET))

        buildUp(122950)
        chorus(138440)
        chorus(146059, drop = true)
        refrain(157548, 3040)
        refrain(165167, 3420)

        line(Word("Stone", 169060, 169570, ICE), Word("heart", 169570, 170490, ROSE, true))
        line(Word("Machine", 170660, 171450), Word("gun", 171450, 172520, ICE))
        line(Word("Firing", 172850, 173340, FIRE), Word("at", 173340, 173510),
            Word("the", 173510, 173730), Word("ones", 173730, 174250), Word("who", 174250, 174620),
            Word("run", 174620, 176330, SUN), pan = 172980..174820)
        line(Word("Stone", 176550, 177040, ICE), Word("heart", 177040, 178080, ROSE))
        line(Word("Loves", 178150, 178510), Word("BULLETPROOF", 178510, 179600, ICE,
            marks = listOf(Mark(3, 225), Mark(6, 440))),
            Word("GLASS", 179600, 183930, ICE, true, listOf(Mark(2, 300), Mark(3, 1190), Mark(4, 3620))),
            pan = 178400..179820)

        chorus(184155)
        chorus(191774)
        chorus(199393)
        chorus(207012, drop = true)
        refrain(226119, 3950)
    }
}
