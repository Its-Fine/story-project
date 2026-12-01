package com.example.story.dto.event;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class ResponseEventDto {
    private Boolean close;

    @JsonProperty("closed")
    public Boolean getClosed() {
        return close;
    }
}
