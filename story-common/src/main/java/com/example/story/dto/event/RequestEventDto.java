package com.example.story.dto.event;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class RequestEventDto {

    @JsonAlias("closed")
    @NotNull(message = "The 'closed' field cannot be empty")
    private Boolean close;
}
