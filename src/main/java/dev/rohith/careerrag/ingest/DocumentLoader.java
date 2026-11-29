package dev.rohith.careerrag.ingest;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

@Component
public class DocumentLoader {

    public LoadedDocument load(Path file) throws IOException {
        String name = file.getFileName().toString();
        String ext = extension(name);
        DocType type = DocType.fromExtension(ext);
        String text = type == DocType.PDF ? readPdf(file) : readText(file);
        // Normalise Windows line endings and strip NUL bytes, which PostgreSQL text columns reject.
        text = text.replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "");
        return new LoadedDocument(file.toAbsolutePath().normalize().toString(), type, name, ext, text);
    }

    public static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1);
    }

    private static String readPdf(Path file) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(file.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(pdf);
        }
    }

    private static String readText(Path file) throws IOException {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (MalformedInputException e) {
            return Files.readString(file, StandardCharsets.ISO_8859_1);
        }
    }
}
