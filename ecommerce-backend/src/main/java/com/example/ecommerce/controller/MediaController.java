package com.example.ecommerce.controller;

import com.example.ecommerce.service.MediaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

/** The owner's photo and video library (admin) and its public, long-cached files. */
@RestController
public class MediaController {
    @Autowired private MediaService media;

    @PostMapping(value = "/api/admin/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public MediaService.Info upload(@RequestParam("file") MultipartFile file,
                                    @RequestParam(value = "thumb", required = false) MultipartFile thumb) throws IOException {
        return media.store(file.getOriginalFilename(), file.getBytes(), thumb == null || thumb.isEmpty() ? null : thumb.getBytes());
    }

    @GetMapping("/api/admin/media")
    public List<MediaService.Info> list() { return media.list(); }

    /** Card-sized copy for a photo uploaded before copies existed. */
    @PutMapping(value = "/api/admin/media/{id}/thumb", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> attachThumb(@PathVariable Long id, @RequestParam("thumb") MultipartFile thumb) throws IOException {
        media.attachThumb(id, thumb.getBytes());
        return ResponseEntity.noContent().build();
    }

    /** Removes every photo and video nothing on the shop uses (files from the last hour are kept). */
    @DeleteMapping("/api/admin/media/unused")
    public MediaService.Cleanup deleteUnused() { return media.deleteUnused(); }

    /** Adds back every photo and video found in R2 that the library does not list (after the database was replaced). */
    @PostMapping("/api/admin/media/restore-from-r2")
    public java.util.Map<String, Integer> restoreFromR2() { return java.util.Map.of("restored", media.restoreFromR2()); }

    @DeleteMapping("/api/admin/media/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        media.delete(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * Public. The checksum is part of the path, so a cached copy is always the right one and may be kept for a year.
     * Files in R2 are a redirect to R2, so photos and videos never pass through this server.
     */
    @GetMapping("/api/media/{id}/{checksum}")
    public ResponseEntity<Resource> serve(@PathVariable Long id, @PathVariable String checksum) {
        return media.find(id, checksum)
                .map(a -> media.publicUrlOf(a) != null
                        ? ResponseEntity.status(302).location(java.net.URI.create(media.publicUrlOf(a)))
                                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                                .<Resource>build()
                        : ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(a.getContentType()))
                        .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                        .header("X-Content-Type-Options", "nosniff")
                        .header("Content-Disposition", "inline")
                        .header("Cross-Origin-Resource-Policy", "cross-origin")
                        .body((Resource) new ByteArrayResource(a.getData())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
