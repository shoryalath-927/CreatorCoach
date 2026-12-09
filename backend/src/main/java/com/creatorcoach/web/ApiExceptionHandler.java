package com.creatorcoach.web;

import com.creatorcoach.instagram.InstagramModels.InstagramApiException;
import com.creatorcoach.service.NotFoundException;
import com.creatorcoach.studio.WorkerClient.WorkerUnavailableException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import com.creatorcoach.web.dto.Dtos.ErrorResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(NotFoundException.class)
    ResponseEntity<ErrorResponse> notFound(NotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorResponse(e.getMessage()));
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class, MethodArgumentNotValidException.class})
    ResponseEntity<ErrorResponse> badRequest(Exception e) {
        return ResponseEntity.badRequest().body(new ErrorResponse(e.getMessage()));
    }

    @ExceptionHandler(WorkerUnavailableException.class)
    ResponseEntity<ErrorResponse> worker(WorkerUnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ErrorResponse(e.getMessage()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ErrorResponse> tooLarge(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(new ErrorResponse("File is too large (max 25 MB)"));
    }

    @ExceptionHandler(InstagramApiException.class)
    ResponseEntity<ErrorResponse> instagram(InstagramApiException e) {
        HttpStatus status = e.getStatus() == 401 || e.getStatus() == 190 ? HttpStatus.UNAUTHORIZED : HttpStatus.BAD_GATEWAY;
        return ResponseEntity.status(status).body(new ErrorResponse(e.getMessage()));
    }
}
