package com.ebs.biocrop.controller;

import com.ebs.biocrop.dto.response.ApiResponse;
import com.ebs.biocrop.service.TranslationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/translate")
@Tag(name = "Translation", description = "Public batch translation for storefront dynamic catalog data.")
public class TranslationController {
    private final TranslationService translationService;

    public TranslationController(TranslationService translationService) {
        this.translationService = translationService;
    }

    public record BatchTranslateRequest(String targetLang, List<String> texts) {}

    @PostMapping("/batch")
    @Operation(summary = "Translate a batch of dynamic storefront strings")
    public ResponseEntity<ApiResponse<Map<String, String>>> translateBatch(
            @RequestBody BatchTranslateRequest request) {
        String lang = request != null ? request.targetLang() : "en";
        List<String> texts = request != null ? request.texts() : List.of();
        Map<String, String> translations = translationService.translateBatch(lang, texts);
        return ResponseEntity.ok(ApiResponse.ok("Translations retrieved", translations));
    }
}
