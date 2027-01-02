package de.tum.cit.aet.hephaestus.notifications.delivery.email;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionEnded;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRef;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.Session;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The SMTP boundary, and the only adapter of {@link #KIND}. Email has no readback, so each message is sent
 * at most once: a send whose outcome the relay left unclear ends {@link EmailOutcome#UNCONFIRMED} and
 * is never sent again. Its Message-ID derives from the action's idempotency key, so a recipient's client can tell one
 * message from another. Delivery policy lives in ADR 0044.
 */
@Component
@OutboundEgressGateway
@ConditionalOnServerRole
public class EmailAdapter implements ActionAdapter {
    /**
     * One email through the SMTP relay. Email has no readback, so it is sent at most once. It may belong to no
     * workspace.
     */
    public static final ActionKind KIND =
            ActionKind.atMostOnce("EMAIL", "email").forInstance();

    private static final Logger log = LoggerFactory.getLogger(EmailAdapter.class);

    static final String EGRESS_OPERATION = "email.send";

    /** The payload names the notice's {@link EmailKind} and holds its event. */
    static final String PAYLOAD_KIND = "kind";

    static final String PAYLOAD_EVENT = "event";

    /** The address of the message that the constructor composes and never sends. */
    private static final String INITIALIZATION_ADDRESS = "initialization@example.invalid";

    private final Optional<JavaMailSender> mailSender;
    private final EmailProperties properties;
    private final OutboundEgressGuard egressGuard;
    private final EmailDeliveryMetrics metrics;
    private final EmailRateLimiter rateLimiter;
    private final ObjectMapper mapper;
    private final Map<EmailKind, EmailNotice<?>> notices = new EnumMap<>(EmailKind.class);

    public EmailAdapter(
            Optional<JavaMailSender> mailSender,
            EmailProperties properties,
            OutboundEgressGuard egressGuard,
            EmailDeliveryMetrics metrics,
            EmailRateLimiter rateLimiter,
            ObjectMapper mapper,
            List<EmailNotice<?>> notices) {
        this.mailSender = mailSender;
        this.properties = properties;
        this.egressGuard = egressGuard;
        this.metrics = metrics;
        this.rateLimiter = rateLimiter;
        this.mapper = mapper;
        for (EmailNotice<?> notice : notices)
            if (this.notices.put(notice.kind(), notice) != null)
                throw new IllegalStateException("Two notices write " + notice.kind());
        // Two concurrent first deliveries raced to initialize InternetAddress, and the loser waited 39 ms with its
        // carrier pinned: a virtual thread that waits for another thread's class initialization keeps its carrier, as
        // one that parks under a native frame does (the provider lookups of a Session, the multipart handler and the
        // SMTP transport load through Class.forName). This constructor runs on a platform thread, so it takes the
        // first delivery's path to the network once and initializes all of them.
        mailSender.ifPresent(sender -> initializeMailClasses(
                sender,
                properties.hasFrom() ? Objects.requireNonNull(properties.from()) : INITIALIZATION_ADDRESS,
                properties.fromName(),
                properties.hasReplyTo() ? properties.replyTo() : null));
    }

    /**
     * Composes a message as a delivery does, writes it nowhere and creates the transport without connecting, so that
     * this thread initializes the classes of a delivery. Composing looks the local host name up once, as the first
     * send would.
     */
    static void initializeMailClasses(JavaMailSender sender, String from, String fromName, @Nullable String replyTo) {
        try {
            MimeMessage message = compose(
                    sender,
                    new EmailMessage(
                            EmailKind.TEST_MESSAGE,
                            INITIALIZATION_ADDRESS,
                            "initialization",
                            "initialization",
                            "<p>initialization</p>",
                            "https://example.invalid/unsubscribe"),
                    Objects.requireNonNull(parseSingleAddress(INITIALIZATION_ADDRESS)),
                    from,
                    fromName,
                    replyTo,
                    "<initialization@example.invalid>");
            message.writeTo(OutputStream.nullOutputStream());
            if (sender instanceof JavaMailSenderImpl configured) {
                // The protocol that JavaMailSenderImpl connects with, as EmailTransportConfiguration resolves it.
                Session session = configured.getSession();
                String protocol = configured.getProtocol();
                if (protocol == null) protocol = session.getProperty("mail.transport.protocol");
                session.getTransport(protocol == null ? JavaMailSenderImpl.DEFAULT_PROTOCOL : protocol)
                        .close();
            }
        } catch (MessagingException | IOException e) {
            // Nothing is sent. A failure only leaves the rest of the classes to the first delivery.
            log.debug(
                    "email: mail class initialization incomplete cause={}",
                    e.getClass().getName());
        }
    }

    @Override
    public ActionKind kind() {
        return KIND;
    }

    /** The write passes its own check, which also knows the address of the composed email ({@link #stillFor}). */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    /** An email is no conversation, so it obeys no switch. */
    @Override
    public @Nullable ActionStopReason switchedOff(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return null;
    }

    /** An email ends no domain row. */
    @Override
    public void holdOwner(ActionRef action) {}

    @Override
    public void ended(ActionEnded ended) {}

    /** The restore barrier suppresses email. SMTP has no readback. */
    @Override
    public CheckResult check(ActionCheck check) {
        return new CheckResult.Unknown();
    }

    /** An email needs no connection of the workspace, and each notice names its own recipients. */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.ADAPTER_DECIDES;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        EmailKind kind = EmailKind.valueOf(attempt.payload().path(PAYLOAD_KIND).asString());
        EmailNotice<?> notice = notices.get(kind);
        if (notice == null) throw new IllegalStateException("No notice writes " + kind);
        Delivery delivery = attempt(notice, attempt);
        if (delivery.outcome() != null) metrics.record(kind, delivery.outcome());
        return delivery.result();
    }

    private Delivery attempt(EmailNotice<?> notice, ActionAttempt attempt) {
        return switch (prepare(notice, attempt.payload().path(PAYLOAD_EVENT))) {
            case EmailNotice.Prepared.Withhold withheld -> withheld(withheld.outcome());
            case EmailNotice.Prepared.Send send -> deliver(notice, send.message(), attempt);
        };
    }

    /**
     * Whether the notice still sends this email to this address. The rate limit and the composition lie between the
     * first answer and the write. It takes no lock: a change that commits after this check is the same to the reader as
     * one that commits after the email left.
     */
    private boolean stillFor(EmailNotice<?> notice, ActionAttempt attempt, EmailMessage message) {
        return prepare(notice, attempt.payload().path(PAYLOAD_EVENT)) instanceof EmailNotice.Prepared.Send send
                && send.message().to().equals(message.to());
    }

    /** The message as the notice builds it now: a retry rechecks who still wants it. */
    private <E> EmailNotice.Prepared prepare(EmailNotice<E> notice, JsonNode event) {
        return notice.prepare(mapper.treeToValue(event, notice.eventType()));
    }

    private static Delivery withheld(EmailOutcome outcome) {
        ActionResult result = switch (outcome) {
            case EXPIRED -> new ActionResult.Cancelled(ActionStopReason.EXPIRED);
            case UNSUBSCRIBED -> new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
            case RESTORE_HOLD -> new ActionResult.Cancelled(ActionStopReason.SILENCED);
            case NOT_CONFIGURED -> new ActionResult.Failed(ActionStopReason.NOT_CONFIGURED);
            case NO_RECIPIENT, INVALID_ADDRESS -> new ActionResult.Failed(ActionStopReason.RECIPIENT_UNAVAILABLE);
            default -> new ActionResult.Failed(ActionStopReason.REJECTED);
        };
        return new Delivery(outcome, result);
    }

    /** The outcome an admin sees for one attempt's result. */
    static EmailOutcome outcome(ActionResult result) {
        return switch (result) {
            case ActionResult.Done done -> EmailOutcome.SENT;
            case ActionResult.Retry retry -> EmailOutcome.UNAVAILABLE;
            case ActionResult.NotWritten refused -> EmailOutcome.RATE_LIMITED;
            case ActionResult.Defer defer -> EmailOutcome.RATE_LIMITED;
            case ActionResult.ToolPaused paused -> EmailOutcome.UNAVAILABLE;
            case ActionResult.Uncertain uncertain -> EmailOutcome.UNCONFIRMED;
            case ActionResult.Reread reread -> EmailOutcome.UNCONFIRMED;
            case ActionResult.Absent absent -> EmailOutcome.UNCONFIRMED;
            case ActionResult.Cancelled cancelled ->
                switch (cancelled.reason()) {
                    case EXPIRED -> EmailOutcome.EXPIRED;
                    case WITHDRAWN -> EmailOutcome.UNSUBSCRIBED;
                    default -> EmailOutcome.RESTORE_HOLD;
                };
            case ActionResult.Abandoned abandoned -> EmailOutcome.UNAVAILABLE;
            case ActionResult.Failed failed ->
                switch (failed.reason()) {
                    case NOT_CONFIGURED -> EmailOutcome.NOT_CONFIGURED;
                    case RECIPIENT_UNAVAILABLE -> EmailOutcome.INVALID_ADDRESS;
                    default -> EmailOutcome.REJECTED;
                };
        };
    }

    /** The outcome for the delivery metric, absent when the attempt lost its lease, and the attempt's result. */
    private record Delivery(@Nullable EmailOutcome outcome, ActionResult result) {}

    private Delivery deliver(EmailNotice<?> notice, EmailMessage message, ActionAttempt attempt) {
        JavaMailSender sender = mailSender.orElse(null);
        String from = properties.from();
        if (sender == null || from == null || !properties.hasFrom()) {
            log.debug("email: not configured, withheld kind={}", message.kind().tag());
            return new Delivery(EmailOutcome.NOT_CONFIGURED, new ActionResult.Failed(ActionStopReason.NOT_CONFIGURED));
        }
        InternetAddress to = parseSingleAddress(message.to());
        if (to == null) {
            log.warn(
                    "email: recipient address invalid, withheld kind={}",
                    message.kind().tag());
            return new Delivery(
                    EmailOutcome.INVALID_ADDRESS, new ActionResult.Failed(ActionStopReason.RECIPIENT_UNAVAILABLE));
        }
        try {
            egressGuard.requireDeliveryAllowed(EGRESS_OPERATION);
        } catch (OutboundEgressSuppressedException e) {
            log.info(
                    "email: The restore hold engaged, withheld kind={}",
                    message.kind().tag());
            return new Delivery(EmailOutcome.RESTORE_HOLD, new ActionResult.Cancelled(ActionStopReason.SILENCED));
        }

        String messageId = messageId(attempt.idempotencyKey(), from);
        MimeMessage mimeMessage;
        try {
            mimeMessage = compose(
                    sender,
                    message,
                    to,
                    from,
                    properties.fromName(),
                    properties.hasReplyTo() ? properties.replyTo() : null,
                    messageId);
        } catch (MessagingException | UnsupportedEncodingException e) {
            log.error(
                    "email: could not build message kind={} messageId={} cause={}",
                    message.kind().tag(),
                    messageId,
                    e.getClass().getName());
            return new Delivery(EmailOutcome.REJECTED, new ActionResult.Failed(ActionStopReason.REJECTED));
        }
        var admission = rateLimiter.acquire(message.kind().optional());
        if (admission instanceof EmailRateLimiter.Deferred deferred) {
            return new Delivery(EmailOutcome.RATE_LIMITED, new ActionResult.Defer(deferred.refill()));
        }
        var permit = (EmailRateLimiter.Permit) admission;
        var changed = new AtomicBoolean();
        boolean begun = attempt.fence().beginWrite(() -> {
            changed.set(!stillFor(notice, attempt, message));
            return !changed.get();
        });
        // The notice says why nothing is sent any more, or writes to the new address.
        if (!begun) permit.release();
        if (changed.get()) return attempt(notice, attempt);
        if (!begun) return new Delivery(null, new ActionResult.Abandoned());
        try {
            sender.send(mimeMessage);
        } catch (MailException e) {
            if (connectionFailed(e)) permit.release();
            return failed(message.kind(), messageId, attempt.attempt(), e);
        }
        log.info("email: sent kind={} messageId={}", message.kind().tag(), messageId);
        return new Delivery(EmailOutcome.SENT, new ActionResult.Done(messageId));
    }

    /** One message's stable Message-ID: the same action never names two messages, and two actions never share one. */
    static String messageId(String idempotencyKey, String from) {
        return "<" + UUID.nameUUIDFromBytes(idempotencyKey.getBytes(StandardCharsets.UTF_8)) + "@" + domainOf(from)
                + ">";
    }

    private static Delivery failed(EmailKind kind, String messageId, int attempt, MailException e) {
        Delivery delivery = classify(e, attempt);
        Throwable root = e.getMostSpecificCause();
        // The exception message can quote the recipient and the relay's reply; the class names are enough
        // to tell "connection refused" from "authentication failed" from "address rejected".
        log.warn(
                "email: delivery {} kind={} messageId={} cause={} rootCause={}",
                Objects.requireNonNull(delivery.outcome()).name().toLowerCase(Locale.ROOT),
                kind.tag(),
                messageId,
                e.getClass().getSimpleName(),
                root.getClass().getName());
        return delivery;
    }

    /**
     * Whether the relay can hold the message. Only a failure that proves it does not is retried: the connection or
     * the login failed, or the relay answered with an SMTP reply code. Any other failure after the message was handed
     * to the transport leaves its delivery unknown.
     */
    private static Delivery classify(MailException e, int attempt) {
        var retry = new Delivery(EmailOutcome.UNAVAILABLE, new ActionResult.Retry(ActionExecutor.backoff(attempt)));
        var rejected = new Delivery(EmailOutcome.REJECTED, new ActionResult.Failed(ActionStopReason.REJECTED));
        if (connectionFailed(e)) return retry;
        if (e instanceof MailSendException sendException) {
            for (Exception failure : sendException.getMessageExceptions()) {
                if (isPermanentFailure(failure)) {
                    return rejected;
                }
                if (hasReplyCode(failure)) {
                    return retry;
                }
            }
        }
        return new Delivery(EmailOutcome.UNCONFIRMED, new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    private static boolean connectionFailed(MailException failure) {
        if (failure instanceof MailAuthenticationException) return true;
        if (!(failure instanceof MailSendException send)) return false;
        // JavaMailSenderImpl records the same connection error against each unsent message.
        Throwable cause = send.getCause();
        return cause != null && send.getFailedMessages().values().stream().anyMatch(error -> same(error, cause));
    }

    private static boolean hasReplyCode(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (replyCode(current) >= 400) {
                return true;
            }
            if (causesItself(current)) {
                break;
            }
        }
        return false;
    }

    private static int replyCode(Throwable failure) {
        return switch (failure) {
            case SMTPSendFailedException smtp -> smtp.getReturnCode();
            case SMTPSenderFailedException smtp -> smtp.getReturnCode();
            case SMTPAddressFailedException smtp -> smtp.getReturnCode();
            default -> 0;
        };
    }

    private static boolean isPermanentFailure(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            int code = replyCode(current);
            if (code >= 400 && code < 600) {
                return code >= 500;
            }
            if (current instanceof SendFailedException sendFailed
                    && sendFailed.getInvalidAddresses() != null
                    && sendFailed.getInvalidAddresses().length > 0) {
                return true;
            }
            if (causesItself(current)) {
                break;
            }
        }
        return false;
    }

    @SuppressWarnings("ReferenceEquality") // the connection failure is the same object, not an equal one
    private static boolean same(Throwable failure, Throwable cause) {
        return failure == cause;
    }

    @SuppressWarnings("ReferenceEquality") // cycle guard: a Jakarta Mail next-exception chain can point at itself
    private static boolean causesItself(Throwable failure) {
        return failure.getCause() == failure;
    }

    /** The message of one delivery, in {@code sender}'s session. The constructor composes one too. */
    private static MimeMessage compose(
            JavaMailSender sender,
            EmailMessage message,
            InternetAddress to,
            String from,
            String fromName,
            @Nullable String replyTo,
            String messageId)
            throws MessagingException, UnsupportedEncodingException {
        MimeMessage mimeMessage = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(
                mimeMessage, MimeMessageHelper.MULTIPART_MODE_MIXED, StandardCharsets.UTF_8.name());
        helper.setFrom(from, fromName);
        helper.setTo(to);
        if (replyTo != null) {
            helper.setReplyTo(replyTo);
        }
        helper.setSubject(message.subject());
        helper.setText(message.text(), message.html());
        // JavaMailSenderImpl keeps an explicitly set Message-ID across saveChanges().
        mimeMessage.setHeader("Message-ID", messageId);
        mimeMessage.setHeader("Auto-Submitted", "auto-generated");
        mimeMessage.setHeader("X-Auto-Response-Suppress", "All");
        String unsubscribeUrl = message.unsubscribeUrl();
        if (unsubscribeUrl != null) {
            mimeMessage.setHeader("List-Unsubscribe", "<" + unsubscribeUrl + ">");
            // RFC 8058 requires HTTPS. Local Mailpit links remain usable without advertising one-click.
            if (unsubscribeUrl.startsWith("https://")) {
                mimeMessage.setHeader("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
            }
        }
        return mimeMessage;
    }

    /** Strict RFC 822 parse of exactly one mailbox; CR/LF or a second address fails it. */
    static @Nullable InternetAddress parseSingleAddress(String address) {
        if (address.isBlank() || address.chars().anyMatch(c -> c == '\r' || c == '\n')) {
            return null;
        }
        try {
            InternetAddress[] parsed = InternetAddress.parse(address, true);
            if (parsed.length != 1 || parsed[0].isGroup()) {
                return null;
            }
            parsed[0].validate();
            return parsed[0];
        } catch (AddressException e) {
            return null;
        }
    }

    private static String domainOf(String address) {
        int at = address.lastIndexOf('@');
        return at < 0 ? "hephaestus.invalid" : address.substring(at + 1);
    }
}
