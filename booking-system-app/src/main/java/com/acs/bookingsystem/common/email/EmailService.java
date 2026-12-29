package com.acs.bookingsystem.common.email;

import static com.acs.bookingsystem.common.email.TemplateType.INVITATION;
import static com.acs.bookingsystem.common.email.TemplateType.RESET_PASSWORD;

import lombok.AllArgsConstructor;
import org.simplejavamail.api.email.Email;
import org.simplejavamail.api.email.EmailPopulatingBuilder;
import org.simplejavamail.api.mailer.Mailer;
import org.simplejavamail.email.EmailBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
@AllArgsConstructor
public class EmailService {
  private static final String RESET_LINK_PLACEHOLDER = "{link}";
  private static final String REGISTRATION_LINK_PLACEHOLDER = "{registrationLink}";

  private final EmailProperties emailProperties;
  private final Mailer mailer;
  private static final Logger LOG = LoggerFactory.getLogger(EmailService.class);

  public void sendPasswordResetEmail(String recipientEmail, String resetLink) {
    EmailProperties.Template template = emailProperties.getTemplate().get(RESET_PASSWORD.getKey());
    String subject = template.getSubject();
    String body = template.getBody().replace(RESET_LINK_PLACEHOLDER, resetLink);
    sendEmail(recipientEmail, subject, body);
  }

  public void sendInvitationEmail(String recipientEmail, String registrationLink) {
    EmailProperties.Template template = emailProperties.getTemplate().get(INVITATION.getKey());
    String body = template.getBody().replace(REGISTRATION_LINK_PLACEHOLDER, registrationLink);
    sendEmail(recipientEmail, template.getSubject(), body);
  }

  private void sendEmail(String recipientEmail, String subject, String content) {
    try {
      EmailPopulatingBuilder builder =
          EmailBuilder.startingBlank()
              .from(emailProperties.getSender().getAddress())
              .to(recipientEmail)
              .withSubject(subject)
              .withPlainText(content);

      String replyTo = emailProperties.getReplyTo();
      if (replyTo != null && !replyTo.isBlank()) {
        builder.withReplyTo(replyTo);
      }
      Email email = builder.buildEmail();

      mailer.sendMail(email);

      LOG.info("Email sent successfully to {}: {}", recipientEmail, email);
    } catch (Exception ex) {
      LOG.error("Failed to send email to {}: {}", recipientEmail, ex.getMessage(), ex);
    }
  }
}
