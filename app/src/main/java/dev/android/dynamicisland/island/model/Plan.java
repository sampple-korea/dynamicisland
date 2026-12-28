package dev.android.dynamicisland.island.model;

/** An assistant's to-do list: {@code states} has one of the constants for each step; {@code now} is what it is doing, or null. */
public record Plan(String[] steps, int[] states, String now) {
    /** Claude's own numbers. */
    public static final int TODO = 1, DOING = 2, DONE = 3;

    public boolean complete() {
        for (int state : states) if (state != DONE) return false;
        return true;
    }

    /** The step under way, else the first one still to do, else the last. */
    public int current() {
        for (int wanted : new int[] {DOING, TODO}) {
            for (int i = 0; i < states.length; i++) if (states[i] == wanted) return i;
        }
        return states.length - 1;
    }
}
