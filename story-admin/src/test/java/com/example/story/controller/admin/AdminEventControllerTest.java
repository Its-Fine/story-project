package com.example.story.controller.admin;

import com.example.story.dto.errors.ResponseErrorDto;
import com.example.story.dto.event.RequestEventDto;
import com.example.story.entity.EventSettingsEntity;
import com.example.story.service.EventService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminEventControllerTest {

    @Test
    void concurrentStatusUpdateReturnsConflict() {
        EventService eventService = mock(EventService.class);
        AdminEventController controller = new AdminEventController(eventService);
        RequestEventDto request = new RequestEventDto();
        request.setClose(true);

        when(eventService.setStatus(request))
                .thenThrow(new ObjectOptimisticLockingFailureException(EventSettingsEntity.class, 1L));

        ResponseEntity<?> response = controller.putStatus(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isInstanceOf(ResponseErrorDto.class);
        assertThat(((ResponseErrorDto) response.getBody()).message)
                .isEqualTo("Event status changed concurrently; retry the request");
    }
}
