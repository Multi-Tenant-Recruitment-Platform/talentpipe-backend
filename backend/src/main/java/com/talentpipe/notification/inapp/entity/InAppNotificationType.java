package com.talentpipe.notification.inapp.entity;

/** What an in-app notification is about. Clients choose the text and the page it opens from this. */
public enum InAppNotificationType {

    /** To the vacancy's team: someone applied. */
    NEW_APPLICATION,

    /** To the vacancy's team, and the interviewers who were still to meet them: the candidate withdrew. */
    APPLICATION_WITHDRAWN,

    /** To the candidate: the status they see changed. */
    APPLICATION_STATUS_CHANGED,

    /** To the interviewers and the candidate. */
    INTERVIEW_SCHEDULED,
    INTERVIEW_RESCHEDULED,
    INTERVIEW_CANCELLED,

    /** To an interviewer who no longer has the interview. */
    INTERVIEW_PANEL_REMOVED,

    /** To an interviewer whose interview is over and who has given no feedback yet. */
    FEEDBACK_OWED
}
