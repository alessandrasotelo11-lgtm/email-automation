/*
 * Click nbfs://nbhost/SystemFileSystem/Templates/Licenses/license-default.txt to change this license
 */

package e.email;


import java.text.Normalizer;
import java.util.*;

import jakarta.mail.*;
import jakarta.mail.internet.*;
import jakarta.mail.search.*;

public class Email {

    // ===================== CONFIG =====================
    private static final String EMAIL = "al@gmail.com";
    private static final String APP_PASSWORD = "password";

    private static final String IMAP_HOST = "imap.gmail.com";
    private static final String SMTP_HOST = "smtp.gmail.com";

    private static final int WINDOW_MINUTES = 5;
    private static final int SLEEP_MS = 5 * 60 * 1000;

    // Prevent re-replying while program runs
    private static final Set<String> repliedIds = new HashSet<>();

    // ===================== MAIN =====================
    public static void main(String[] args) {
        System.out.println(" Rodízio Bot Started at " + new Date());

        while (true) {
            try {
                checkLastWindow();
            } catch (Exception e) {
                System.err.println("!! Error: " + e.getMessage());
                e.printStackTrace();
            }

            try {
                System.out.println("... Sleeping 5 minutes...\n");
                Thread.sleep(SLEEP_MS);
            } catch (InterruptedException ignored) {}
        }
    }

    // ========= CHECK EMAILS IN LAST 5 MINUTES =======
    private static void checkLastWindow() throws Exception {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imap.connectiontimeout", "8000");
        props.put("mail.imap.timeout", "8000");

        Session session = Session.getInstance(props);

        try (Store store = session.getStore("imaps")) {
            System.out.println("- Connecting to Gmail IMAP...");
            store.connect(IMAP_HOST, EMAIL, APP_PASSWORD);
            System.out.println(" Connected.");

            // INBOX + All Mail (covers Promotions/Social)
            checkFolder(store, "INBOX");
            checkFolder(store, "[Gmail]/All Mail");
        }
    }

    private static void checkFolder(Store store, String folderName) throws Exception {
        Folder folder = store.getFolder(folderName);
        if (folder == null || !folder.exists()) return;

        folder.open(Folder.READ_WRITE);

        Date cutoff = minutesAgo(WINDOW_MINUTES);

        // OBS:
        // Gmail IMAP can't filter "last 5 minutes" reliably on the server.
        // So we search "today" and filter by time in Java.
        SearchTerm today = new ReceivedDateTerm(ComparisonTerm.GE, startOfToday());
        Message[] messages = folder.search(today);

        System.out.println("- Folder: " + folderName + " | Today emails (server): " + messages.length);

        for (Message msg : messages) {
            // Prevent auto-reply loops
            if (isAutoSubmitted(msg)) continue;

            // Skip messages already answered
            if (isAnswered(msg)) continue;

            Date received = msg.getReceivedDate();
            if (received == null) continue;

            // HARD FILTER: only last 5 minutes
            if (received.before(cutoff)) continue;

            String id = safeMessageId(msg);
            if (repliedIds.contains(id)) continue;

            String subject = decodeHeader(msg.getSubject());
            System.out.println("----");
            System.out.println("Received: " + received);
            System.out.println("Subject: " + subject);

            if (!mentionsRodizio(msg)) {
                System.out.println(" Skipping: no rodizio keyword");
                continue;
            }

            sendReply(msg);

            // Mark + remember
            repliedIds.add(id);
            try { msg.setFlag(Flags.Flag.ANSWERED, true); } catch (Exception ignored) {}

            System.out.println("Successfully Replied.");
        }

        folder.close(false);
    }

    // === KEYWORD CHECK
    private static boolean mentionsRodizio(Message msg) {
        try {
            String subject = normalize(decodeHeader(msg.getSubject()));
            String body = normalize(extractText(msg));
            // Accent-safe: rodízio -> rodizio, rodízios -> rodizios
            return subject.contains("rodizio") || body.contains("rodizio");
        } catch (Exception e) {
            return false;
        }
    }

    // === TEXT EXTRACTION 
    private static String extractText(Part part) throws Exception {
        if (part.isMimeType("text/plain")) {
            Object c = part.getContent();
            return c == null ? "" : c.toString();
        }
        if (part.isMimeType("text/html")) {
            Object c = part.getContent();
            String html = c == null ? "" : c.toString();
            return html.replaceAll("<[^>]*>", " ");
        }
        if (part.isMimeType("multipart/*")) {
            Multipart mp = (Multipart) part.getContent();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < mp.getCount(); i++) {
                sb.append(extractText(mp.getBodyPart(i))).append("\n");
            }
            return sb.toString();
        }
        return "";
    }

    // == Catching words inside emails
    private static String normalize(String text) {
        if (text == null) return "";
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .toLowerCase();
    }

    private static String decodeHeader(String s) {
        if (s == null) return "";
        try {
            return MimeUtility.decodeText(s);
        } catch (Exception e) {
            return s;
        }
    }

    private static boolean isAutoSubmitted(Message msg) {
        try {
            return msg.getHeader("Auto-Submitted") != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isAnswered(Message msg) {
        try {
            return msg.isSet(Flags.Flag.ANSWERED);
        } catch (Exception e) {
            return false;
        }
    }

    private static String safeMessageId(Message msg) {
        try {
            String[] ids = msg.getHeader("Message-ID");
            if (ids != null && ids.length > 0) return ids[0];
        } catch (Exception ignored) {}
        return "NO-ID-" + System.currentTimeMillis();
    }

    private static Date minutesAgo(int minutes) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.MINUTE, -minutes);
        return cal.getTime();
    }

    private static Date startOfToday() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTime();
    }

    // === REPLYIG
    private static void sendReply(Message original) throws Exception {
        Session smtp = smtpSession();
        MimeMessage reply = new MimeMessage(smtp);

        reply.setFrom(new InternetAddress(EMAIL, "Alessandra"));

        Address[] replyTo = original.getReplyTo();
        Address[] from = original.getFrom();
        reply.setRecipients(Message.RecipientType.TO,
                (replyTo != null && replyTo.length > 0) ? replyTo : from);

        reply.setSubject("Re: " + decodeHeader(original.getSubject()));

        reply.setText("""
                Hi! 😊

                Thank you for your interest in our Rodízio!

                The Rodízio price is $80 per person. 🍽️
                It includes our special selection of dishes and drinks.

                Let me know if you’d like to reserve a spot!

                — Alessandra
                """);

        reply.setHeader("Auto-Submitted", "auto-replied");
        Transport.send(reply);
    }

    private static Session smtpSession() {
        Properties props = new Properties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.host", SMTP_HOST);
        props.put("mail.smtp.port", "587");

        return Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(EMAIL, APP_PASSWORD);
            }
        });
    }
}