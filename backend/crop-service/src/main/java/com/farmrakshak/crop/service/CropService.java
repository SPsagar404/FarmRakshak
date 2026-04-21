package com.farmrakshak.crop.service;

import com.farmrakshak.crop.entity.CropAnalysis;
import com.farmrakshak.crop.entity.CropUpload;
import com.farmrakshak.crop.repository.CropAnalysisRepository;
import com.farmrakshak.crop.repository.CropUploadRepository;
import com.farmrakshak.shared.constants.KafkaTopics;
import com.farmrakshak.shared.event.AnalysisResultEvent;
import com.farmrakshak.shared.event.CropAnalysisEvent;
import com.farmrakshak.shared.exception.ResourceNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CropService {

    private final CropUploadRepository uploadRepository;
    private final CropAnalysisRepository analysisRepository;
    private final ImageStorageService imageStorageService;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final DiseaseAlertService diseaseAlertService;

    @Transactional
    public Map<String, Object> uploadAndAnalyze(MultipartFile file, UUID userId, UUID userCropId) {
        String objectName = imageStorageService.uploadImage(file, userId.toString());

        CropUpload upload = CropUpload.builder()
                .userId(userId)
                .userCropId(userCropId)
                .imageUrl(objectName)
                .originalFilename(file.getOriginalFilename())
                .fileSize(file.getSize())
                .mimeType(file.getContentType())
                .status("PROCESSING")
                .build();
        upload = uploadRepository.save(upload);

        // Publish Kafka event for async AI analysis
        String fullImageUrl = imageStorageService.getPresignedUrl(objectName);
        CropAnalysisEvent event = CropAnalysisEvent.builder()
                .analysisId(upload.getId().toString())
                .imageUrl(fullImageUrl)
                .userId(userId.toString())
                .build();

        try {
            kafkaTemplate.send(KafkaTopics.CROP_ANALYSIS_TOPIC, userId.toString(), event);
            log.info("Published crop analysis event: uploadId={}", upload.getId());
        } catch (Exception e) {
            log.error("Failed to publish Kafka event, marking for retry", e);
            upload.setStatus("PENDING_RETRY");
            uploadRepository.save(upload);
        }

        return Map.of(
                "uploadId", upload.getId().toString(),
                "status", upload.getStatus(),
                "imageUrl", objectName
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getAnalysisResult(UUID uploadId) {
        CropUpload upload = uploadRepository.findById(uploadId)
                .orElseThrow(() -> new ResourceNotFoundException("CropUpload", "id", uploadId.toString()));

        Map<String, Object> result = new java.util.HashMap<>();
        result.put("uploadId", upload.getId().toString());
        result.put("status", upload.getStatus());
        result.put("imageUrl", imageStorageService.getPresignedUrl(upload.getImageUrl()));
        result.put("createdAt", upload.getCreatedAt().toString());

        analysisRepository.findByUploadId(uploadId).ifPresent(analysis -> {
            result.put("diseaseName", analysis.getDiseaseName());
            result.put("confidence", analysis.getConfidence());
            result.put("description", analysis.getDescription());
            result.put("treatment", analysis.getTreatment());
            result.put("prevention", analysis.getPrevention());
            result.put("analyzedAt", analysis.getAnalyzedAt() != null ? analysis.getAnalyzedAt().toString() : null);
        });

        return result;
    }

    @Transactional
    public void processAnalysisResult(AnalysisResultEvent event) {
        UUID uploadId = UUID.fromString(event.getAnalysisId());
        CropUpload upload = uploadRepository.findById(uploadId).orElse(null);
        if (upload == null) {
            log.warn("Upload not found for analysis result: {}", event.getAnalysisId());
            return;
        }

        upload.setStatus(event.getStatus());
        uploadRepository.save(upload);

        CropAnalysis analysis = CropAnalysis.builder()
                .uploadId(uploadId)
                .diseaseName(event.getDiseaseName())
                .confidence(event.getConfidence() != null ? BigDecimal.valueOf(event.getConfidence()) : null)
                .description(event.getDescription())
                .treatment(event.getTreatment() != null ? String.join("|||", event.getTreatment()) : null)
                .prevention(event.getPrevention() != null ? String.join("|||", event.getPrevention()) : null)
                .analyzedAt(Instant.now())
                .build();
        analysisRepository.save(analysis);

        log.info("Analysis result stored: uploadId={}, disease={}", uploadId, event.getDiseaseName());

        // Broadcast disease alert to nearby farmers (async, non-blocking)
        if (event.getDiseaseName() != null
                && !"Healthy".equalsIgnoreCase(event.getDiseaseName())
                && "COMPLETED".equals(event.getStatus())) {
            diseaseAlertService.broadcastDiseaseAlert(event);
        }
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> getHistory(UUID userId, Pageable pageable) {
        return uploadRepository.findByUserIdOrderByCreatedAtDesc(userId, pageable)
                .map(upload -> {
                    Map<String, Object> item = new java.util.HashMap<>();
                    item.put("uploadId", upload.getId().toString());
                    item.put("status", upload.getStatus());
                    item.put("imageUrl", imageStorageService.getPresignedUrl(upload.getImageUrl()));
                    item.put("createdAt", upload.getCreatedAt().toString());
                    analysisRepository.findByUploadId(upload.getId()).ifPresent(a -> {
                        item.put("diseaseName", a.getDiseaseName());
                        item.put("confidence", a.getConfidence());
                    });
                    return item;
                });
    }
}
