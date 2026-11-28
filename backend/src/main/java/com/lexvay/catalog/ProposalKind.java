package com.lexvay.catalog;

/** What a catalog proposal states. The payload type of each kind is in {@link ProposalPayload}. */
public enum ProposalKind {
    PROGRAM_TOTAL_CREDITS(ProposalPayload.TotalCredits.class),
    REQUIRED_COURSE(ProposalPayload.RequiredCourse.class),
    CHOICE_GROUP(ProposalPayload.ChoiceGroup.class),
    PRACTICUM_HOURS(ProposalPayload.Hours.class),
    INTERNSHIP_HOURS(ProposalPayload.Hours.class),
    COURSE_DESCRIPTION(ProposalPayload.CourseDescription.class);

    private final Class<? extends ProposalPayload> payloadType;

    ProposalKind(Class<? extends ProposalPayload> payloadType) {
        this.payloadType = payloadType;
    }

    public Class<? extends ProposalPayload> payloadType() {
        return payloadType;
    }
}
