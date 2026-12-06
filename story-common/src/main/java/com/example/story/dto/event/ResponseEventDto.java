package com.example.story.dto.event;

import com.example.story.entity.EventStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class ResponseEventDto {
    private EventStatus status;
    private Boolean close;
    private Boolean applicationsOpen;
    private Boolean finished;

    @JsonProperty("closed")
    public Boolean getClosed() {
        return close;
    }
}
