package mr.gov.finances.sgci.service;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

import org.springframework.web.multipart.MultipartFile;

/** Reconnaît un document à ses premiers octets, sans croire le type annoncé par le navigateur. */
final class SignatureFichier {

    private SignatureFichier() {
    }

    /** Le contenu est celui d'un PDF, d'une image, d'un Word ou d'un Excel, et correspond à l'extension. */
    static boolean reconnue(MultipartFile fichier) {
        byte[] tete;
        try (InputStream in = fichier.getInputStream()) {
            tete = in.readNBytes(1024);
        } catch (IOException e) {
            return false;
        }
        String nom = fichier.getOriginalFilename() == null ? "" : fichier.getOriginalFilename().toLowerCase(Locale.ROOT);
        String extension = nom.contains(".") ? nom.substring(nom.lastIndexOf('.') + 1) : "";
        String debut = new String(tete, java.nio.charset.StandardCharsets.ISO_8859_1);
        return switch (extension) {
            // La norme tolère quelques octets avant l'en-tête du PDF.
            case "pdf" -> debut.contains("%PDF-");
            case "png" -> debut.startsWith("\u0089PNG");
            case "jpg", "jpeg" -> debut.startsWith("\u00FF\u00D8\u00FF");
            case "gif" -> debut.startsWith("GIF8");
            case "bmp" -> debut.startsWith("BM");
            case "webp" -> debut.startsWith("RIFF") && debut.startsWith("WEBP", 8);
            case "docx", "xlsx" -> debut.startsWith("PK");
            case "doc", "xls" -> debut.startsWith("\u00D0\u00CF\u0011\u00E0");
            default -> false;
        };
    }
}
