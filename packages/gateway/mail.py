"""Emails the results of the tasks from a Gmail account to itself."""

import smtplib
import ssl
from email.message import EmailMessage

FAILED = "The task failed. You can try it again in the app."


def send(file, subject, text):
    """`file` has GMAIL_USER and GMAIL_APP_PASSWORD, one per line. False if there is no account."""
    if not file.exists():
        return False
    account = dict(line.strip().split("=", 1) for line in file.read_text().splitlines() if "=" in line)
    message = EmailMessage()
    message["From"] = message["To"] = account["GMAIL_USER"]
    message["Subject"] = " ".join(subject.split())
    message.set_content(text)
    with smtplib.SMTP_SSL("smtp.gmail.com", 465, timeout=30, context=ssl.create_default_context()) as smtp:
        smtp.login(account["GMAIL_USER"], account["GMAIL_APP_PASSWORD"])
        smtp.send_message(message)
    return True
