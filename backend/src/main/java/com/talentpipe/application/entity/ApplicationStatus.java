package com.talentpipe.application.entity;

public enum ApplicationStatus {
    APPLIED,
    IN_REVIEW,
    SHORTLISTED,
    REJECTED,
    WITHDRAWN;

    /**
     * Whether a recruiter may change an application from this status to
     * {@code target}. A shortlisting or a rejection can be taken back into
     * review, and a rejection, often the AI's, can be overruled by
     * shortlisting; withdrawing is the candidate's alone, and final.
     */
    public boolean canBeChangedByRecruiterTo(ApplicationStatus target) {
        return switch (this) {
            case APPLIED -> target == IN_REVIEW || target == SHORTLISTED || target == REJECTED;
            case IN_REVIEW -> target == SHORTLISTED || target == REJECTED;
            case SHORTLISTED -> target == IN_REVIEW || target == REJECTED;
            case REJECTED -> target == IN_REVIEW || target == SHORTLISTED;
            case WITHDRAWN -> false;
        };
    }
}
