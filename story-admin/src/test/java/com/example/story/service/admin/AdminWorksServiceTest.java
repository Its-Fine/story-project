package com.example.story.service.admin;

import com.example.story.dto.works.RequestWorkRatingDto;
import com.example.story.dto.works.ResponseWorkAdminDto;
import com.example.story.entity.UserEntity;
import com.example.story.entity.WorkEntity;
import com.example.story.mapper.WorkMapper;
import com.example.story.repository.ApplicationRepository;
import com.example.story.repository.UserRepository;
import com.example.story.repository.WorkRepository;
import com.example.story.service.EventService;
import com.example.story.service.storage.StorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminWorksServiceTest {

    private final WorkRepository works = mock(WorkRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final WorkMapper mapper = mock(WorkMapper.class);
    private final StorageService storage = mock(StorageService.class);
    private final EventService eventService = mock(EventService.class);
    private final AdminWorksService service = new AdminWorksService(
            works, mock(ApplicationRepository.class), users, mapper, storage, eventService);

    @BeforeEach
    void authenticateWorkRater() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "admin@example.com", null,
                        List.of(new SimpleGrantedAuthority("work:rate"))));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void ratingUpdatesOnlyDatabaseMetadataAndDoesNotTouchStorage() {
        UserEntity admin = new UserEntity();
        admin.setEmail("admin@example.com");

        WorkEntity work = new WorkEntity();
        work.setId(7L);
        work.setFileName("unchanged-object.png");
        work.setBroken(false);

        RequestWorkRatingDto request = new RequestWorkRatingDto();
        request.setRate(84);

        ResponseWorkAdminDto response = new ResponseWorkAdminDto();

        when(users.findByEmail("admin@example.com")).thenReturn(Optional.of(admin));
        when(works.findById(7L)).thenReturn(Optional.of(work));
        when(works.saveAndFlush(work)).thenReturn(work);
        when(mapper.entityToWorkAdminDto(work)).thenReturn(response);

        assertThat(service.updateRating(7L, request)).isSameAs(response);
        assertThat(work.getRate()).isEqualTo(84);
        assertThat(work.getIsRated()).isTrue();
        assertThat(work.getRatedBy()).isEqualTo("admin@example.com");
        assertThat(work.getRatedAt()).isNotNull();
        assertThat(work.getFileName()).isEqualTo("unchanged-object.png");
        verifyNoInteractions(storage);
    }

    @Test
    void finishedContestRejectsRatingChanges() {
        when(eventService.isFinished()).thenReturn(true);

        assertThatThrownBy(() -> service.updateRating(7L, new RequestWorkRatingDto()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("finished");
        verifyNoInteractions(works);
    }
}
