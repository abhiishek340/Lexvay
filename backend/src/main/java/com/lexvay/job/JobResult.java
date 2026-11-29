package com.lexvay.job;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * What a job reports when it succeeds, stored with its completion and returned by {@code GET /jobs/{id}} as an object whose
 * {@code type} names the job type. One record per job type that has a result; the others have none.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes(@JsonSubTypes.Type(ProposeFactsResult.class))
public sealed interface JobResult permits ProposeFactsResult {
}
