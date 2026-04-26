package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import jakarta.mail.Authenticator
import jakarta.mail.Message
import jakarta.mail.PasswordAuthentication
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Properties

object EmailManager {
    suspend fun sendMailGeneric(subject: String, text: String, to: String, application: ApplicationData) {
        if (application.emailConfig == null) {
            return
        }

        val props = Properties().apply {
            put("mail.smtp.auth", "true")
            put("mail.smtp.starttls.enable", "true")
            put("mail.smtp.host", application.emailConfig.hostName)
            put("mail.smtp.port", "587")
        }

        val session = Session.getInstance(props, object : Authenticator() {
            override fun getPasswordAuthentication()
                = PasswordAuthentication(application.emailConfig.username, application.emailConfig.password)
        })

        val message = MimeMessage(session)

        val fromAddress = withContext(Dispatchers.IO) {
            InternetAddress(application.emailConfig.sender, "1.9 GDPS Support")
        }

        val toAddress = withContext(Dispatchers.IO) { InternetAddress(to) }

        message.setFrom(fromAddress)
        message.setRecipient(Message.RecipientType.TO, toAddress)

        message.subject = subject
        message.setText(text)

        withContext(Dispatchers.IO) {
            Transport.send(message)
        }
    }

    suspend fun sendPasswordResetEmail(to: String, token: String, application: ApplicationData) {
        val resetUrl = application.generalConfig.toolsPageUrl + "/tools/account/reset-password?k=$token"

        this.sendMailGeneric(
            "1.9 GDPS Password Reset",
            """
                Reset your password at the following link:
                $resetUrl

                If you did not request a password reset, please ignore this email!
                Do not reply as this inbox is not monitored.
            """.trimIndent(),
            to,
            application
        )
    }

    suspend fun sendAccountVerificationEmail(to: String, token: String, application: ApplicationData) {
        val resetUrl = application.generalConfig.toolsPageUrl + "/tools/account/verify-account?k=$token"

        this.sendMailGeneric(
            "1.9 GDPS Account Verification",
            """
                Thank you for creating a 1.9 GDPS account! Please verify your account with the following link:
                $resetUrl

                If you did not create a 1.9 GDPS account, please ignore this email!
                Do not reply as this inbox is not monitored.
            """.trimIndent(),
            to,
            application
        )
    }
}