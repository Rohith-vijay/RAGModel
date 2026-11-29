package dev.rohith.careerrag.ingest;

public record LoadedDocument(String sourcePath, DocType type, String title, String extension, String text) {}
