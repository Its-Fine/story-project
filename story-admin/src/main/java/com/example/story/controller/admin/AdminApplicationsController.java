package com.example.story.controller.admin;

import com.example.story.dto.errors.ResponseErrorDto;
import com.example.story.dto.applications.RequestApplicationStatusDto;
import com.example.story.exception.ResourceNotFoundException;
import com.example.story.service.admin.AdminApplicationsService;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

@RestController
@PreAuthorize("hasAuthority(T(com.example.story.security.Permissions).APPLICATION_READ_ANY)")
@RequestMapping("/api/v1/admin/applications")
@RequiredArgsConstructor
public class AdminApplicationsController {

    private final AdminApplicationsService adminApplicationService;

    @GetMapping()
    public ResponseEntity<?> getAllBy(@RequestParam(required = false) Long userId, @RequestParam(required = false) Long conId,
                                      @RequestParam(required = false) Long count, @RequestParam(required = false) Long page)
    {
        try {
            return ResponseEntity.ok().body(adminApplicationService.obtainAll(userId, conId, count, page));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ResponseErrorDto(e.getMessage()));
        }
    }

    @GetMapping("/count")
    public ResponseEntity<?> getCountBy(@RequestParam(required = false) Long userId, @RequestParam(required = false) Long conId)
    {
        try {
            return ResponseEntity.ok().body(adminApplicationService.obtainCount(userId, conId));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ResponseErrorDto(e.getMessage()));
        }
    }

    @GetMapping("/{appId}")
    public ResponseEntity<?> getByAppId(@PathVariable Long appId)
    {
        try {
            return ResponseEntity.ok().body(adminApplicationService.obtainByAppId(appId));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ResponseErrorDto(e.getMessage()));
        }
    }

    @PatchMapping("/{appId}/status")
    @PreAuthorize("hasAuthority(T(com.example.story.security.Permissions).APPLICATION_MODERATE)")
    public ResponseEntity<?> updateStatus(@PathVariable Long appId,
                                          @RequestBody @Validated RequestApplicationStatusDto dto) {
        try {
            return ResponseEntity.ok(adminApplicationService.updateStatus(appId, dto));
        } catch (ObjectOptimisticLockingFailureException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ResponseErrorDto("Application was changed by another administrator"));
        } catch (ResourceNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ResponseErrorDto(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ResponseErrorDto(e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ResponseErrorDto(e.getMessage()));
        }
    }
}
