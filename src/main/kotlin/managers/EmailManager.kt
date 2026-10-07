package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import jakarta.mail.Authenticator
import jakarta.mail.Message
import jakarta.mail.PasswordAuthentication
import jakarta.mail.SendFailedException
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.AddressException
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Properties

object EmailManager {
    context(application: ApplicationData)
    suspend fun sendMailGeneric(subject: String, text: String, to: String): Result<Unit> {
        if (application.emailConfig == null) {
            return Result.success(Unit)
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

        val toAddress = try {
            withContext(Dispatchers.IO) { InternetAddress(to) }
        } catch (e: AddressException) {
            return Result.failure(e)
        }

        message.setFrom(fromAddress)
        message.setRecipient(Message.RecipientType.TO, toAddress)

        message.subject = subject
        message.setText(text)

        try {
            withContext(Dispatchers.IO) {
                Transport.send(message)
            }
        } catch (e: SendFailedException) {
            return Result.failure(e)
        }

        return Result.success(Unit)
    }

    context(application: ApplicationData)
    suspend fun sendPasswordResetEmail(to: String, token: String): Result<Unit> {
        val resetUrl = application.generalConfig.toolsPageUrl + "/account/continue-reset?k=$token"

        return this.sendMailGeneric(
            "1.9 GDPS Password Reset",
            """
                Reset your password at the following link:
                $resetUrl

                If you did not request a password reset, please ignore this email!
                Do not reply as this inbox is not monitored.
            """.trimIndent(),
            to,
        )
    }

    context(application: ApplicationData)
    suspend fun sendAccountVerificationEmail(to: String, token: String): Result<Unit> {
        val resetUrl = application.generalConfig.toolsPageUrl + "/account/verify-account?k=$token"

        return this.sendMailGeneric(
            "1.9 GDPS Account Verification",
            """
                Thank you for creating a 1.9 GDPS account! Please verify your account with the following link:
                $resetUrl

                If you did not create a 1.9 GDPS account, please ignore this email!
                Do not reply as this inbox is not monitored.
            """.trimIndent(),
            to,
        )
    }

    context(application: ApplicationData)
    suspend fun sendDeletionConfirmationEmail(to: String, token: String): Result<Unit> {
        val resetUrl = application.generalConfig.toolsPageUrl + "/account/confirm-deletion?k=$token"

        return this.sendMailGeneric(
            "1.9 GDPS Account Deletion",
            """
                Please confirm your account deletion at the following link:
                $resetUrl

                As a reminder, you will have two weeks upon clicking the link to cancel the deletion.

                If you did not request this, immediately reset your password as your account has likely been compromised.
                Do not reply as this inbox is not monitored.
            """.trimIndent(),
            to,
        )
    }
}