package com.example.story.controller;

import com.example.story.dto.errors.ResponseErrorDto;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionHandlerTest {

    @Test
    void methodSecurityDenialReturnsForbidden() {
        ApiExceptionHandler handler = new ApiExceptionHandler();

        ResponseEntity<ResponseErrorDto> response =
                handler.handleAccessDenied(new AccessDeniedException("denied"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message).isEqualTo("Forbidden");
    }
}
