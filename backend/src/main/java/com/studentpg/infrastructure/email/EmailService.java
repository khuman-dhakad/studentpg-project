package com.studentpg.infrastructure.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

@Service
public class EmailService {

    private static final Logger logger = LoggerFactory.getLogger(EmailService.class);

    private final JavaMailSender mailSender;
    private final RestTemplate restTemplate;

    public EmailService(
            @Autowired(required = false) JavaMailSender mailSender,
            @Autowired(required = false) RestTemplate restTemplate
    ) {
        this.mailSender = mailSender;
        this.restTemplate = restTemplate;
    }

    @Value("${brevo.url}")
    private String brevoUrl;

    @Value("${mail.from:studentpg.support@gmail.com}")
    private String fromEmail;

    @Value("${mail.sender.name:StudentPG}")
    private String senderName;

    @Value("${brevo.api.key:}")
    private String brevoApiKey;

    @Value("${brevo.sender.email:}")
    private String brevoSenderEmail;

    @Value("${brevo.sender.name:StudentPG}")
    private String brevoSenderName;

    public void sendOtpEmail(String toEmail, String otp) {
        validateOtpRequest(toEmail, otp);

        String normalizedEmail = toEmail.trim().toLowerCase();
        sendEmailWithFallback(normalizedEmail, otp, "StudentPG - Password Reset Code",
                "Hello,\n\nYour password reset code is: " + otp + "\n\nThis code will expire in 10 minutes.\nIf you did not request this, please ignore this email.\n\n- StudentPG Team",
                "<p>Hello,</p><p>Your password reset code is: <strong>" + otp + "</strong></p><p>This code will expire in 10 minutes.</p><p>If you did not request this, please ignore this email.</p>");
    }

    public void sendRegistrationOtpEmail(String toEmail, String otp) {
        sendRegistrationOtpEmail(toEmail, otp, null);
    }

    public void sendRegistrationOtpEmail(String toEmail, String otp, String businessName) {
        validateOtpRequest(toEmail, otp);

        String normalizedEmail = toEmail.trim().toLowerCase();
        String safeName = sanitizeDisplayLabel(businessName);
        String textContext = safeName.isEmpty() ? "" : "Requested for: " + safeName + "\n";
        String htmlContext = safeName.isEmpty() ? "" : "<p>Requested for: <strong>" + escapeHtml(safeName) + "</strong></p>";
        sendEmailWithFallback(normalizedEmail, otp, "StudentPG - Email Verification Code",
                "Hello,\n\n" + textContext + "Your email verification code is: " + otp + "\n\nThis code will expire in 10 minutes.\nIf you did not request this, please ignore this email.\n\n- StudentPG Team",
                "<p>Hello,</p>" + htmlContext + "<p>Your email verification code is: <strong>" + otp + "</strong></p><p>This code will expire in 10 minutes.</p><p>If you did not request this, please ignore this email.</p>");
    }

    private static String sanitizeDisplayLabel(String value) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (cleaned.length() > 50) {
            cleaned = cleaned.substring(0, 50);
        }
        return cleaned;
    }

    private static String escapeHtml(String input) {
        return input
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    public void sendSupportEmail(String toEmail, String subject, String textBody, String htmlBody) {
        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException("Support email recipient is required");
        }

        String effectiveFrom = (fromEmail != null && !fromEmail.isBlank()) ? fromEmail : "studentpg.support@gmail.com";
        String effectiveSenderName = (senderName != null && !senderName.isBlank()) ? senderName : "StudentPG";
        String effectiveSender = effectiveSenderName + " <" + effectiveFrom + ">";

        if (mailSender != null) {
            try {
                SimpleMailMessage message = new SimpleMailMessage();
                message.setFrom(effectiveSender);
                message.setTo(toEmail);
                message.setSubject(subject);
                message.setText(textBody);
                mailSender.send(message);
                logger.info("Support email sent successfully via SMTP");
                return;
            } catch (MailException ex) {
                logger.warn("SMTP delivery failed for support email ({}). Falling back to Brevo if configured.",
                        ex.getClass().getSimpleName());
                if (brevoApiKey == null || brevoApiKey.isBlank()) {
                    throw new MailSendException("No SMTP or Brevo provider is configured for support email", ex);
                }
            }
        }

        if (brevoApiKey != null && !brevoApiKey.isBlank()) {
            String senderEmail = (brevoSenderEmail != null && !brevoSenderEmail.isBlank()) ? brevoSenderEmail : effectiveFrom;
            String senderDisplayName = (brevoSenderName != null && !brevoSenderName.isBlank()) ? brevoSenderName : effectiveSenderName;
            try {
                sendOtpEmailViaBrevo(toEmail, "support", subject, htmlBody, textBody, senderEmail, senderDisplayName);
                return;
            } catch (Exception ex) {
                logger.error("Brevo API delivery failed for support email ({})", ex.getClass().getSimpleName());
                throw new MailSendException("Support email provider failed", ex);
            }
        }

        throw new MailSendException("No SMTP or Brevo provider is configured for support email");
    }

    private void validateOtpRequest(String toEmail, String otp) {
        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException("Recipient email is required");
        }
        if (!toEmail.matches("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$")) {
            throw new IllegalArgumentException("Invalid email address.");
        }
        if (otp == null || otp.isBlank()) {
            throw new IllegalArgumentException("OTP is required");
        }
        if (!otp.matches("\\d{6}")) {
            throw new IllegalArgumentException("OTP must contain exactly 6 digits.");
        }
    }

    private void sendEmailWithFallback(String toEmail, String otp, String subject, String textBody, String htmlBody) {
        String effectiveFrom = (fromEmail != null && !fromEmail.isBlank()) ? fromEmail : "studentpg.support@gmail.com";
        String effectiveSenderName = (senderName != null && !senderName.isBlank()) ? senderName : "StudentPG";
        String effectiveSender = (effectiveSenderName != null && !effectiveSenderName.isBlank())
                ? effectiveSenderName + " <" + effectiveFrom + ">"
                : effectiveFrom;

        if (mailSender != null) {
            try {
                sendOtpEmailViaSmtp(toEmail, otp, subject, textBody, effectiveSender);
                return;
            } catch (MailException ex) {
                logger.warn("SMTP delivery failed for OTP email ({}). Attempting Brevo API fallback.",
                        ex.getClass().getSimpleName());
                if (brevoApiKey == null || brevoApiKey.isBlank()) {
                    throw ex;
                }
            }
        }

        if (brevoApiKey != null && !brevoApiKey.isBlank()) {
            try {
                sendOtpEmailViaBrevo(toEmail, otp, subject, htmlBody, textBody, effectiveFrom, effectiveSenderName);
                return;
            } catch (Exception ex) {
                logger.error("Brevo API fallback failed for OTP email ({})", ex.getClass().getSimpleName());
                throw new MailSendException("Email delivery provider failed", ex);
            }
        }

        throw new MailSendException("No email delivery provider is configured for OTP emails");
    }

    private void sendOtpEmailViaSmtp(String toEmail, String otp, String subject, String textBody, String effectiveSender) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(effectiveSender);
        message.setTo(toEmail);
        message.setSubject(subject);
        message.setText(textBody);

        try {
            if (mailSender == null) {
                throw new IllegalStateException("Mail sender is not configured");
            }
            mailSender.send(message);
            logger.info("OTP email sent successfully via SMTP");
        } catch (MailException ex) {
            logger.error("Failed to send OTP email via SMTP ({})", ex.getClass().getSimpleName());
            throw ex;
        }
    }

    private void sendOtpEmailViaBrevo(String toEmail, String otp, String subject, String htmlBody, String textBody, String effectiveFrom, String effectiveSenderName) {
        if (restTemplate == null) {
            throw new IllegalStateException("Brevo REST client is not configured");
        }

        String senderEmail = (brevoSenderEmail != null && !brevoSenderEmail.isBlank()) ? brevoSenderEmail : effectiveFrom;
        String senderName = (brevoSenderName != null && !brevoSenderName.isBlank()) ? brevoSenderName : effectiveSenderName;

        Map<String, Object> payload = Map.of(
                "sender", Map.of("name", senderName, "email", senderEmail),
                "to", List.of(Map.of("email", toEmail)),
                "subject", subject,
                "htmlContent", htmlBody,
                "textContent", textBody
        );

        HttpHeaders headers = new HttpHeaders();
        headers.set("api-key", brevoApiKey.trim());
        headers.setContentType(MediaType.APPLICATION_JSON);

        HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

        try {
            ResponseEntity<String> response = restTemplate.postForEntity(
                    brevoUrl,
                    request,
                    String.class
            );
            String category = "support".equals(otp) ? "Support" : "OTP";
            logger.info("{} email sent successfully via Brevo API with status {}", category, response.getStatusCode());
        } catch (HttpStatusCodeException ex) {
            String category = "support".equals(otp) ? "support" : "OTP";
            logger.error("Failed to send {} email via Brevo API (status: {}, type: {})",
                    category, ex.getStatusCode(), ex.getClass().getSimpleName());
            throw ex;
        } catch (RestClientException ex) {
            String category = "support".equals(otp) ? "support" : "OTP";
            logger.error("Failed to send {} email via Brevo API ({})", category, ex.getClass().getSimpleName());
            throw ex;
        }
    }
}
