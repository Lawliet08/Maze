package com.hollows.maze;

/**
 * The story, told across seven chapters, one per maze. Twenty years ago you were playing hide and
 * seek with your little sister Wren. You were the seeker, you gave up, and she was never found.
 * Tonight her music box is playing under the house again.
 *
 * Each chapter has a card shown before it, memories that come back as you pick up its keys,
 * the words written on its walls, and how big the handprints on those walls are. The last chapter
 * has no keys: you follow the music to the bottom, and how it ends depends on whether you find
 * her before the music box runs down.
 */
public final class Story {
    private Story() {
    }

    public static final int CHAPTERS = 7, FINALE = 7;

    public static final String[] NUMERALS = {"I", "II", "III", "IV", "V", "VI", "VII"};

    public static final String[] TITLES = {
            "THE CELLAR", "THE SEARCH", "STILL HIDING", "IT COUNTS", "GROWING", "ONE NOTE SHORT", "FOUND",
    };

    /** The card shown before each chapter: paragraphs revealed one at a time. */
    public static final String[][] CARDS = {
            {
                    "Twenty years ago you were twelve, your sister Wren was seven, and the two of you were playing hide and seek.",
                    "You were the seeker. You counted to a hundred, looked for a while, got bored, and went to bed.",
                    "Nobody ever found her. All they found was her music box, on the bottom step of the cellar stairs. You kept it on your shelf for twenty years.",
                    "Tonight it isn't on the shelf. The cellar door is open, and from somewhere far below, you can hear it playing.",
            },
            {
                    "Below the cellar the brick gives way to stone: tunnels that were old before the town was built.",
                    "Twenty years ago, men came down here with ropes and lamps. They searched for thirty-one days.",
                    "On the last day, one of them swore he heard a little girl singing, very far below.",
                    "They sealed the cellar the next morning.",
            },
            {
                    "In an alcove you find a nest of blankets, black with damp, and one small shoe.",
                    "Scratched into the stone around it are tally marks. One for every day. Hundreds of them. Then thousands.",
                    "She didn't get lost down here. She was hiding.",
                    "She was waiting for you to come and find her.",
            },
            {
                    "When it sees you, it stops. It stands very still, and it stares.",
                    "You know this. You played this game a thousand times.",
                    "It isn't deciding whether to come for you.",
                    "It's counting.",
            },
            {
                    "The handprints on the walls are getting bigger.",
                    "The tally marks climb higher up the stone: past where a child could reach, then past where you can.",
                    "Nobody grows up down here. They only grow.",
            },
            {
                    "The music box game was hers. The seeker wound the box, and had until it ran down to find her.",
                    "You never once did. The box always ran down one note short of the end, and she would sing the last note from wherever she was hiding. And you had lost.",
                    "The music is very close now.",
            },
            {
                    "No more keys. No more doors. This is the bottom.",
                    "Somewhere in the dark, the music box is playing.",
                    "Follow it. Wind it.",
                    "And this time, find her.",
            },
    };

    /** What comes back to you as you pick up a chapter's keys, in order (the last key opens the door instead). */
    public static final String[][] MEMORIES = {
            {
                    "You counted to a hundred in the hall. You heard the cellar door. You didn't go down.",
                    "It was dark down there, and you were twelve, and it was only a game.",
            },
            {
                    "A brass tag on the key: SEARCH PARTY. The names have worn away.",
                    "You remember the dogs. They sat at the top of the cellar stairs and would not go down.",
                    "Your mother sat on the bottom step every night for a year, winding the music box.",
            },
            {
                    "Tangled round the key: a blue hair clip with a little plastic bird on it. You bought her that.",
                    "Her best hiding places were always the ones you'd never think to look.",
                    "The first tally marks are in crayon. The rest are not.",
                    "Under them, carefully, in a child's capitals: STILL HIDING.",
            },
            {
                    "She always counted out loud. She always skipped seven.",
                    "When she found you, she'd jump out at you shrieking with laughter. You hated it.",
                    "That scream when it comes for you. You've heard it before, a long time ago. Higher.",
                    "Ready or not, here I come.",
                    "Whoever gets caught is it. Those were the rules.",
            },
            {
                    "The handprints are the size of yours now. The next ones are bigger.",
                    "A small dress, folded neatly on a ledge. Outgrown a long time ago.",
                    "Scratched into the stone in letters as long as your arm: STILL HERE.",
                    "There are tooth marks on this key.",
                    "You begin to understand why the searchers stopped coming down.",
            },
            {
                    "The tune is the one your mother used to hum. Wren was the only one who knew the words.",
                    "The box was a birthday present. She was seven for nine days.",
                    "Somewhere ahead you can hear it slowing down, the way it always did.",
                    "Someone is humming along with it. Very low.",
                    "She always hid where you would never look. Usually right behind you.",
            },
            {},
    };

    /**
     * Words on the walls, eight per chapter: the first six are painted where the level is built,
     * the last two appear behind you as scares. Short enough to read from a few metres away.
     */
    public static final String[][] WRITINGS = {
            {"COME AND FIND ME", "NO PEEKING", "WREN WAS HERE", "GO BACK TO BED", "ONLY A GAME", "DON'T COME DOWN",
                    "TURN AROUND", "YOU GAVE UP"},
            {"TEAM 2 TURN BACK", "ROPE ENDS HERE", "WE HEARD HER", "DAY 31", "DON'T FOLLOW IT", "NOT HER VOICE",
                    "WHY DID YOU COME", "THEY GAVE UP TOO"},
            {"STILL HIDING", "COME FIND ME", "IT'S DARK", "I'M COLD", "I CAN WAIT", "WHERE ARE YOU",
                    "WARMER", "YOU NEVER LOOK"},
            {"1 2 3 4 5 6 8", "READY OR NOT", "NO PEEKING", "I SEE YOU", "COUNT TO 100", "YOU'RE IT",
                    "98 99 100", "HERE I COME"},
            {"STILL HERE", "BIGGER NOW", "TOO BIG TO HIDE", "I GREW", "CAN'T FIT", "LOOK AT ME",
                    "DON'T LOOK AT ME", "WARMER"},
            {"LISTEN", "ONE NOTE SHORT", "WIND IT", "SING IT", "ALMOST", "HOTTER",
                    "BEHIND YOU", "BOILING"},
            {"FIND ME", "FIND ME", "PLEASE", "FIND ME", "THIS WAY", "FIND ME",
                    "HOTTER", "BEHIND YOU"},
    };

    /** How long the handprints on the walls are (metres): a child's at first, then they grow. */
    public static final float[] HANDS = {0.15f, 0.16f, 0.15f, 0.22f, 0.3f, 0.34f, 0.36f};

    /** Whispered, between the scares. */
    public static final String[] WHISPERS = {
            "come and find me", "ninety-eight... ninety-nine...", "i can see you", "you never look",
            "no peeking", "ready or not", "you gave up", "it's my turn",
    };

    // ---------------------------------------------------------------- the finale

    public static final String FINALE_WIND = "WIND IT";
    public static final String FINALE_FIND = "FIND HER";
    public static final String FINALE_FIND_SUB = "before it runs down";
    public static final String FINALE_HINT = "...behind you";
    public static final String[] FOUND_LINES = {
            "found you.",
            "Twenty years, and she was still hiding.",
            "She was only ever waiting for you to look.",
    };

    // ---------------------------------------------------------------- the endings

    public static final int ENDING_FOUND = 1, ENDING_LOST = 2;

    public static final String[] ENDING_TITLE = {"", "FOUND", "YOU'RE IT"};

    public static final String[][] ENDINGS = {
            {},
            {
                    "You sat down next to her in the dark, the way you used to when she couldn't sleep.",
                    "She didn't move again. She had been hiding for such a long time.",
                    "When the battery died, you climbed the stairs by feel, and closed the cellar door behind you.",
                    "You never wound the music box again.",
                    "Some nights it plays anyway. All the way to the end.",
            },
            {
                    "She sang the last note, the way she always did. You lost. You always lost.",
                    "Her hands were very gentle.",
                    "That was a long time ago now. You don't remember your name. But you remember the rules.",
                    "Far above you, a cellar door is opening. Someone is coming down the stairs, following the music.",
                    "Ready or not.",
            },
    };

    /** The line under the title once an ending has been seen. */
    public static final String[] TITLE_AFTER = {
            "find the keys.   find the door.   don't let it find you.",
            "all the way to the end.",
            "ready or not.",
    };

    public static int chapterIndex(int level) {
        return Math.max(0, Math.min(CHAPTERS - 1, level - 1));
    }
}
