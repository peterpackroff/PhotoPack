package notify

import (
	"bytes"
	"context"
	"crypto/tls"
	"encoding/base64"
	"errors"
	"fmt"
	"io"
	"mime"
	"mime/multipart"
	"mime/quotedprintable"
	"net"
	"net/mail"
	"net/smtp"
	"net/textproto"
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

// Picture is a PNG inside a mail. The HTML shows it as "cid:" and its ID.
type Picture struct {
	ID   string
	Data []byte
}

// Body is what a mail says. Without HTML it is a plain text message; with it, Text is for programs that show no HTML.
type Body struct {
	Text, HTML string
	Pictures   []Picture
}

// SendMail sends one plain text message.
func SendMail(ctx context.Context, m store.MailSetup, to, subject, body string) error {
	return SendBody(ctx, m, to, subject, Body{Text: body})
}

// SendBody sends one message, with HTML and pictures when it has them.
func SendBody(ctx context.Context, m store.MailSetup, to, subject string, body Body) error {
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

func writeMail(w io.Writer, from, to *mail.Address, subject string, body Body) error {
	subject = strings.NewReplacer("\r", " ", "\n", " ").Replace(subject)
	kind, coding, content := "text/plain; charset=utf-8", "Content-Transfer-Encoding: quoted-printable\r\n", new(bytes.Buffer)
	var err error
	if body.HTML == "" {
		err = writeQuoted(content, body.Text)
	} else {
		coding = ""
		kind, err = writeAlternatives(content, body)
	}
	if err != nil {
		return err
	}
	if _, err := fmt.Fprintf(w, "From: %s\r\nTo: %s\r\nSubject: %s\r\nDate: %s\r\nMIME-Version: 1.0\r\nContent-Type: %s\r\n%s\r\n",
		from.String(), to.String(), mime.QEncoding.Encode("utf-8", subject), time.Now().Format(time.RFC1123Z), kind, coding); err != nil {
		return err
	}
	_, err = w.Write(content.Bytes())
	return err
}

func writeQuoted(w io.Writer, text string) error {
	q := quotedprintable.NewWriter(w)
	if _, err := io.WriteString(q, text+"\r\n"); err != nil {
		return err
	}
	return q.Close()
}

// writeAlternatives writes the text, and the HTML together with its pictures. It returns the content type of the whole.
func writeAlternatives(w io.Writer, body Body) (string, error) {
	quoted := func(to *multipart.Writer, kind, text string) error {
		part, err := to.CreatePart(textproto.MIMEHeader{"Content-Type": {kind + "; charset=utf-8"}, "Content-Transfer-Encoding": {"quoted-printable"}})
		if err != nil {
			return err
		}
		return writeQuoted(part, text)
	}
	either := multipart.NewWriter(w)
	if err := quoted(either, "text/plain", body.Text); err != nil {
		return "", err
	}
	var inner bytes.Buffer
	related := multipart.NewWriter(&inner)
	if err := quoted(related, "text/html", body.HTML); err != nil {
		return "", err
	}
	for _, p := range body.Pictures {
		part, err := related.CreatePart(textproto.MIMEHeader{"Content-Type": {"image/png"}, "Content-Transfer-Encoding": {"base64"},
			"Content-Id": {"<" + p.ID + ">"}, "Content-Disposition": {`inline; filename="` + p.ID + `.png"`}})
		if err != nil {
			return "", err
		}
		for text := base64.StdEncoding.EncodeToString(p.Data); text != ""; {
			n := min(len(text), 76)
			if _, err := io.WriteString(part, text[:n]+"\r\n"); err != nil {
				return "", err
			}
			text = text[n:]
		}
	}
	if err := related.Close(); err != nil {
		return "", err
	}
	part, err := either.CreatePart(textproto.MIMEHeader{"Content-Type": {`multipart/related; type="text/html"; boundary="` + related.Boundary() + `"`}})
	if err != nil {
		return "", err
	}
	if _, err := part.Write(inner.Bytes()); err != nil {
		return "", err
	}
	return `multipart/alternative; boundary="` + either.Boundary() + `"`, either.Close()
}
