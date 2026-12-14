package com.mian02.campus.module.care.controller;

import com.mian02.campus.module.care.service.CareExportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 关怀与求助记录导出（对应 Python app/api/care_export.py）。
 * CSV 统一 UTF-8 BOM + CRLF，Excel 直接打开不乱码。
 */
@RestController
@RequestMapping("/api/care-center/export")
@RequiredArgsConstructor
public class CareExportController {

    private static final MediaType CSV = MediaType.parseMediaType("text/csv; charset=utf-8");

    private final CareExportService exportService;

    @GetMapping("/events.csv")
    public ResponseEntity<byte[]> exportEvents() {
        return file(exportService.exportEvents());
    }

    @GetMapping("/visits.csv")
    public ResponseEntity<byte[]> exportVisits() {
        return file(exportService.exportVisits());
    }

    @GetMapping("/praises.csv")
    public ResponseEntity<byte[]> exportPraises() {
        return file(exportService.exportPraises());
    }

    @GetMapping("/help.csv")
    public ResponseEntity<byte[]> exportHelpRequests(@RequestParam(value = "status", required = false) String status) {
        return file(exportService.exportHelpRequests(status));
    }

    @GetMapping("/psychology.csv")
    public ResponseEntity<byte[]> exportPsychology() {
        return file(exportService.exportPsychology());
    }

    private ResponseEntity<byte[]> file(CareExportService.CsvFile csv) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(CSV);
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"" + csv.filename() + "\"");
        return new ResponseEntity<>(csv.content(), headers, org.springframework.http.HttpStatus.OK);
    }
}
