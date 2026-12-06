package com.example.story.dto.event;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.example.story.entity.EventStatus;
import jakarta.validation.constraints.AssertTrue;
import lombok.Data;

@Data
public class RequestEventDto {

    @JsonAlias("closed")
    private Boolean close;

    private EventStatus status;

    @AssertTrue(message = "Either 'status' or legacy 'closed' field must be provided")
    public boolean isStatusSpecified() {
        return status != null || close != null;
    }
}
