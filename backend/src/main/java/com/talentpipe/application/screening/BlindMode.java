package com.talentpipe.application.screening;

import com.talentpipe.pipeline.entity.StageType;

/**
 * The one blind-hiring visibility rule for every recruiter-facing application
 * view. While blind mode is active (on the vacancy or company-wide), a
 * candidate's identity stays hidden until the application reaches the Onboard
 * stage.
 */
public final class BlindMode {

    private BlindMode() {
        // utility
    }

    /** Whether the candidate's identity should be hidden in this view. */
    public static boolean hidesIdentity(boolean blindModeActive, StageType stageType) {
        return blindModeActive && stageType != StageType.ONBOARD;
    }

    /** Same rule when the stage type is carried as its JSON/database name. */
    public static boolean hidesIdentity(boolean blindModeActive, String stageType) {
        return blindModeActive && !StageType.ONBOARD.name().equals(stageType);
    }

    /** The blind label used by lists and the review panel, in arrival order. */
    public static String applicantLabel(long arrivalNumber) {
        return "Applicant #" + arrivalNumber;
    }
}
