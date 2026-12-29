package notify

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"io"
	"mime"
	"mime/quotedprintable"
	"net"
	"net/mail"
	"net/smtp"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// ErrMailServer means that the mail server itself could not be used: not reached, no encryption, or a refused login or
// sender. A refused receiver is not this.
var ErrMailServer = errors.New("the mail server could not be used")

// mailTLS is changed by the tests, which have a certificate of their own.
var mailTLS = func(host string) *tls.Config { return &tls.Config{ServerName: host, MinVersion: tls.VersionTLS12} }

// auth is PLAIN, or LOGIN for a server that offers only that. Unlike smtp.PlainAuth it also logs in without encryption,
// which only happens when the administrator has chosen "None".
type auth struct {
	user, password string
	login          bool
}

func (a *auth) Start(info *smtp.ServerInfo) (string, []byte, error) {
	a.login = !slices.Contains(info.Auth, "PLAIN") && slices.Contains(info.Auth, "LOGIN")
	if a.login {
		return "LOGIN", nil, nil
	}
	return "PLAIN", []byte("\x00" + a.user + "\x00" + a.password), nil
}

func (a *auth) Next(challenge []byte, more bool) ([]byte, error) {
	if !more {
		return nil, nil
	}
	if a.login {
		if strings.HasPrefix(strings.ToLower(string(challenge)), "user") {
			return []byte(a.user), nil
		}
		return []byte(a.password), nil
	}
	return nil, errors.New("unexpected question from the mail server")
}

// SendMail sends one plain text message.
func SendMail(ctx context.Context, m store.MailSetup, to, subject, body string) error {
	from, err := mail.ParseAddress(m.Sender)
	if err != nil {
		return fmt.Errorf("%w: the sender is not a mail address", ErrMailServer)
	}
	rcpt, err := mail.ParseAddress(to)
	if err != nil {
		return errors.New("the receiver is not a mail address")
	}
	broken := func(err error) error { return fmt.Errorf("%w: %v", ErrMailServer, err) }
	ctx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	conn, err := (&net.Dialer{}).DialContext(ctx, "tcp", net.JoinHostPort(m.Host, strconv.Itoa(m.Port)))
	if err != nil {
		return broken(err)
	}
	defer conn.Close()
	deadline, _ := ctx.Deadline()
	_ = conn.SetDeadline(deadline)
	if m.Security == "tls" {
		conn = tls.Client(conn, mailTLS(m.Host))
	}
	c, err := smtp.NewClient(conn, m.Host)
	if err != nil {
		return broken(err)
	}
	defer c.Close()
	if m.Security == "starttls" {
		if err := c.StartTLS(mailTLS(m.Host)); err != nil {
			return broken(err)
		}
	}
	if m.User != "" {
		if err := c.Auth(&auth{user: m.User, password: m.Password}); err != nil {
			return broken(err)
		}
	}
	if err := c.Mail(from.Address); err != nil {
		return broken(err)
	}
	if err := c.Rcpt(rcpt.Address); err != nil {
		return err
	}
	w, err := c.Data()
	if err != nil {
		return err
	}
	if err := writeMail(w, from, rcpt, subject, body); err != nil {
		return err
	}
	if err := w.Close(); err != nil {
		return err
	}
	_ = c.Quit()
	return nil
}

func writeMail(w io.Writer, from, to *mail.Address, subject, body string) error {
	subject = strings.NewReplacer("\r", " ", "\n", " ").Replace(subject)
	_, err := fmt.Fprintf(w, "From: %s\r\nTo: %s\r\nSubject: %s\r\nDate: %s\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n",
		from.String(), to.String(), mime.QEncoding.Encode("utf-8", subject), time.Now().Format(time.RFC1123Z))
	if err != nil {
		return err
	}
	q := quotedprintable.NewWriter(w)
	if _, err := io.WriteString(q, body+"\r\n"); err != nil {
		return err
	}
	return q.Close()
}
