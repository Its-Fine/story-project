package com.example.story.service;

import com.example.story.dto.event.RequestEventDto;
import com.example.story.dto.event.ResponseEventDto;
import com.example.story.entity.EventSettingsEntity;
import com.example.story.entity.EventStatus;
import com.example.story.entity.UserEntity;
import com.example.story.repository.ApplicationRepository;
import com.example.story.repository.EventSettingsRepository;
import com.example.story.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.example.story.utilities.Helpers.getCurrentUser;
import static com.example.story.security.AuthorizationRules.requireAuthority;
import static com.example.story.security.Permissions.EVENT_MANAGE;

@Service
@RequiredArgsConstructor
public class EventService {

    private static final short EVENT_SETTINGS_ID = 1;

    private final EventSettingsRepository eventSettingsRepository;
    private final ApplicationRepository applicationRepository;
    private final UserRepository userRepository;

    // Administrator

    @Transactional
    public ResponseEventDto setStatus(RequestEventDto dto) {
        requireAuthority(EVENT_MANAGE);
        EventSettingsEntity settings = getOrCreateSettings();
        EventStatus currentStatus = resolveStatus(settings);
        EventStatus requestedStatus = resolveRequestedStatus(dto);
        validateTransition(currentStatus, requestedStatus);

        settings.setStatus(requestedStatus);
        settings.setApplicationsClosed(requestedStatus != EventStatus.APPLICATIONS_OPEN);
        EventSettingsEntity savedSettings = eventSettingsRepository.saveAndFlush(settings);
        return response(savedSettings);
    }

    // Public

    @Transactional(readOnly = true)
    public ResponseEventDto getStatus() {
        return eventSettingsRepository.findById(EVENT_SETTINGS_ID)
                .map(this::response)
                .orElseGet(() -> response(EventStatus.APPLICATIONS_OPEN));
    }

    // --

    @Transactional(readOnly = true)
    public boolean isApplicationsClosed() {
        return getCurrentStatus() != EventStatus.APPLICATIONS_OPEN;
    }

    @Transactional(readOnly = true)
    public boolean isDraft() {
        return getCurrentStatus() == EventStatus.DRAFT;
    }

    @Transactional(readOnly = true)
    public boolean isFinished() {
        return getCurrentStatus() == EventStatus.FINISHED;
    }

    @Transactional(readOnly = true)
    public EventStatus getCurrentStatus() {
        return eventSettingsRepository.findById(EVENT_SETTINGS_ID)
                .map(this::resolveStatus)
                .orElse(EventStatus.APPLICATIONS_OPEN);
    }

    @Transactional(readOnly = true)
    public Boolean getClosed() {
        EventStatus status = getCurrentStatus();
        if (status == EventStatus.DRAFT || status == EventStatus.FINISHED) {
            return true;
        }
        UserEntity user = getCurrentUser(userRepository);
        return status == EventStatus.APPLICATIONS_CLOSED
                && !Boolean.TRUE.equals(user.getClosedAccess());
    }

    private EventSettingsEntity getOrCreateSettings() {
        return eventSettingsRepository.findById(EVENT_SETTINGS_ID).orElseGet(() -> {
            EventSettingsEntity settings = new EventSettingsEntity();
            settings.setId(EVENT_SETTINGS_ID);
            settings.setApplicationsClosed(false);
            settings.setStatus(EventStatus.APPLICATIONS_OPEN);
            return settings;
        });
    }

    private EventStatus resolveRequestedStatus(RequestEventDto dto) {
        if (dto.getStatus() != null && dto.getClose() != null) {
            boolean statusClosed = dto.getStatus() != EventStatus.APPLICATIONS_OPEN;
            if (statusClosed != dto.getClose()) {
                throw new IllegalArgumentException("The lifecycle status conflicts with the legacy closed flag");
            }
        }
        if (dto.getStatus() != null) {
            return dto.getStatus();
        }
        return Boolean.TRUE.equals(dto.getClose())
                ? EventStatus.APPLICATIONS_CLOSED
                : EventStatus.APPLICATIONS_OPEN;
    }

    private EventStatus resolveStatus(EventSettingsEntity settings) {
        if (settings.getStatus() != null) {
            return settings.getStatus();
        }
        return Boolean.TRUE.equals(settings.getApplicationsClosed())
                ? EventStatus.APPLICATIONS_CLOSED
                : EventStatus.APPLICATIONS_OPEN;
    }

    private void validateTransition(EventStatus current, EventStatus requested) {
        if (current == requested) {
            return;
        }

        boolean allowed = switch (current) {
            case DRAFT -> requested == EventStatus.APPLICATIONS_OPEN;
            case APPLICATIONS_OPEN -> requested == EventStatus.APPLICATIONS_CLOSED
                    || requested == EventStatus.DRAFT && applicationRepository.count() == 0;
            case APPLICATIONS_CLOSED -> requested == EventStatus.APPLICATIONS_OPEN
                    || requested == EventStatus.FINISHED;
            case FINISHED -> requested == EventStatus.APPLICATIONS_CLOSED;
        };

        if (!allowed) {
            throw new IllegalStateException(
                    "Contest status cannot be changed from " + current + " to " + requested);
        }
    }

    private ResponseEventDto response(EventSettingsEntity settings) {
        return response(resolveStatus(settings));
    }

    private ResponseEventDto response(EventStatus status) {
        ResponseEventDto result = new ResponseEventDto();
        result.setStatus(status);
        result.setApplicationsOpen(status == EventStatus.APPLICATIONS_OPEN);
        result.setClose(status != EventStatus.APPLICATIONS_OPEN);
        result.setFinished(status == EventStatus.FINISHED);
        return result;
    }
}
