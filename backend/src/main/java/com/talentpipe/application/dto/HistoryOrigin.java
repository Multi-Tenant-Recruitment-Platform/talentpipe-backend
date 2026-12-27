package com.talentpipe.application.dto;

/**
 * Who (or what) caused one application history line.
 *
 * <ul>
 *   <li>{@link #SYSTEM} — the platform itself (submission, candidate withdrawal); no actor</li>
 *   <li>{@link #AUTOMATIC} — AI screening (including a screening failure or skip)</li>
 *   <li>{@link #MANUAL} — a company member (recruiter/owner) moved or decided the application</li>
 * </ul>
 */
public enum HistoryOrigin {
    SYSTEM,
    AUTOMATIC,
    MANUAL
}
