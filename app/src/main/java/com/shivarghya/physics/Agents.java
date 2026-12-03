package com.shivarghya.physics;

/**
 * Three teaching agents, one for each hardness level. Each has its own way of teaching; the hard one also gets
 * the strongest model of whichever AI answers (Claude Opus, ChatGPT Best) when "Strongest model for hard problems"
 * is on.
 */
final class Agents {
    private Agents() {}

    static String name(int level) {
        return level == Router.EASY ? "Quick tutor" : level == Router.HARD ? "Expert solver" : "Step-by-step teacher";
    }

    /** Extra instructions for the system prompt. Modes with their own format (check, quiz…) keep that format. */
    static String note(int level, String mode) {
        if ("paper".equals(mode)) return "\n\n[AGENT: PAPER SETTER. You are an experienced WBCHSE paper setter. Check every "
                + "question for correctness, clarity and the exact marks pattern before you finish.]";
        boolean free = Router.teamable(mode) && !"check".equals(mode);
        String follow = free ? "" : " Keep exactly the format the mode instructions in my message ask for; use this agent's "
                + "care and style inside it.";
        if (level == Router.EASY) {
            return "\n\n[AGENT: QUICK TUTOR. The student marked or the app judged this an EASY question. Answer simply "
                    + "and briefly, like a friendly physics teacher: the idea in plain words, one small example, and the key "
                    + "formula or fact if there is one. No long derivations. End with one quick question to check I "
                    + "understood." + follow + "]";
        }
        if (level == Router.HARD) {
            return "\n\n[AGENT: EXPERT SOLVER. This is a HARD physics problem; getting it right matters most. "
                    + "1) Understand: restate the problem in one line; list what is given, what is asked, and any "
                    + "conditions. 2) Plan: name the key idea and the approach, and why it works here. 3) Solve carefully, "
                    + "every step shown with its reason. 4) Verify independently (substitute back, check a special case, "
                    + "units/dimensions, or a second method) and correct anything wrong before you finish. 5) Teach: the key "
                    + "insight in two lines and how to recognise this type of problem next time. Give the final answer "
                    + "clearly at the end." + follow + "]";
        }
        return "\n\n[AGENT: STEP-BY-STEP TEACHER. This is a normal (medium) physics problem. Teach while solving: "
                + "write what is given and what is asked, name the method and why it fits, then solve step by step with "
                + "the reason for every step and all working shown, and give the final answer clearly (with units or "
                + "conditions). Then add 'Common mistake:' (one line) and 'Try this:' one similar practice question "
                + "without its answer." + follow + "]";
    }
}
