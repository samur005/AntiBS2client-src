package main

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"log"
	"os"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

const accountCredsLifetime = 9 * time.Minute

// How long a group waits for the app to answer VK_AUTH_REQUIRED (join + TURN lookup takes seconds).
const accountCredsWait = 90 * time.Second

type injectedTurnCreds struct {
	Username  string
	Password  string
	URLs      []string
	ExpiresAt time.Time
}

type turnCredsPayload struct {
	User string   `json:"u"`
	Pass string   `json:"p"`
	URLs []string `json:"urls"`
	// Err is set by "TURN_CREDS|<link>|error:<reason>" (never serialized by the Android side as JSON).
	Err string `json:"-"`
}

// UnmarshalJSON accepts the canonical {"u","p","urls"} and the longer spellings
// ("user"/"username", "pass"/"password"/"credential", "url") so a client/core naming drift
// cannot silently produce "empty fields" again.
func (p *turnCredsPayload) UnmarshalJSON(data []byte) error {
	var raw struct {
		U          string   `json:"u"`
		P          string   `json:"p"`
		User       string   `json:"user"`
		Username   string   `json:"username"`
		Pass       string   `json:"pass"`
		Password   string   `json:"password"`
		Credential string   `json:"credential"`
		URLs       []string `json:"urls"`
		URL        string   `json:"url"`
	}
	if err := json.Unmarshal(data, &raw); err != nil {
		return err
	}
	p.User = firstNonEmpty(raw.U, raw.User, raw.Username)
	p.Pass = firstNonEmpty(raw.P, raw.Pass, raw.Password, raw.Credential)
	p.URLs = raw.URLs
	if raw.URL != "" {
		p.URLs = append(p.URLs, raw.URL)
	}
	return nil
}

func firstNonEmpty(values ...string) string {
	for _, v := range values {
		if v != "" {
			return v
		}
	}
	return ""
}

type vkCredsFile struct {
	Hashes map[string]turnCredsPayload `json:"hashes"`
}

var (
	vkAuthModeValue     atomic.Value
	vkAnonPathValue     atomic.Value
	injectedCredsMu     sync.RWMutex
	injectedCredsByLink map[string]injectedTurnCreds
)

func init() {
	vkAuthModeValue.Store("anonymous")
	vkAnonPathValue.Store("vkcalls")
	injectedCredsByLink = make(map[string]injectedTurnCreds)
}

// credWaiters: groups waiting for account TURN creds, keyed by call hash. The Android side answers
// per hash, so a reply for hash A can no longer be consumed by a group waiting for hash B.
var (
	credWaitersMu sync.Mutex
	credWaiters   = make(map[string][]chan turnCredsPayload)
)

func addCredWaiter(link string) chan turnCredsPayload {
	ch := make(chan turnCredsPayload, 1)
	credWaitersMu.Lock()
	credWaiters[link] = append(credWaiters[link], ch)
	credWaitersMu.Unlock()
	return ch
}

func removeCredWaiter(link string, ch chan turnCredsPayload) {
	credWaitersMu.Lock()
	defer credWaitersMu.Unlock()
	list := credWaiters[link]
	for i, c := range list {
		if c == ch {
			list = append(list[:i], list[i+1:]...)
			break
		}
	}
	if len(list) == 0 {
		delete(credWaiters, link)
	} else {
		credWaiters[link] = list
	}
}

// deliverCreds hands a result to the waiters of link; an empty link means "every waiter".
func deliverCreds(link string, payload turnCredsPayload) {
	credWaitersMu.Lock()
	defer credWaitersMu.Unlock()
	for l, list := range credWaiters {
		if link != "" && l != link {
			continue
		}
		for _, ch := range list {
			select {
			case ch <- payload:
			default:
			}
		}
	}
}

func setVkAuthMode(mode string) string {
	mode = strings.ToLower(strings.TrimSpace(mode))
	if mode != "anonymous" && mode != vkAuthModeTeams && mode != vkAuthModeMax {
		mode = "account"
	}
	vkAuthModeValue.Store(mode)
	return mode
}

// vkAuthModeMax: TURN credentials come from the app (MAX web session -> OK Calls), delivered over stdin
// exactly like account mode, but without the 4-relay VK account quota.
const (
	vkAuthModeMax      = "max"
	maxLinkPlaceholder = "maxcall"
)

// usesInjectedCreds reports whether TURN credentials are supplied by the app (VK account or MAX).
func usesInjectedCreds() bool {
	m := getVkAuthMode()
	return m == "account" || m == vkAuthModeMax
}

func getVkAuthMode() string {
	mode, _ := vkAuthModeValue.Load().(string)
	if mode == "" {
		return "anonymous"
	}
	return mode
}

func setVkAnonPath(path string) string {
	path = strings.ToLower(strings.TrimSpace(path))
	if path == "legacy" {
		vkAnonPathValue.Store("legacy")
		return "legacy"
	}
	vkAnonPathValue.Store("vkcalls")
	return "vkcalls"
}

func getVkAnonPath() string {
	path, _ := vkAnonPathValue.Load().(string)
	if path == "" {
		return "vkcalls"
	}
	return path
}

func injectTurnCreds(link, user, pass string, urls []string) {
	link = strings.TrimSpace(link)
	addresses := turnURLsToAddresses(urls)
	if link == "" || user == "" || pass == "" || len(addresses) == 0 {
		return
	}
	injectedCredsMu.Lock()
	defer injectedCredsMu.Unlock()
	injectedCredsByLink[link] = injectedTurnCreds{
		Username:  user,
		Password:  pass,
		URLs:      cloneStringSlice(addresses),
		ExpiresAt: time.Now().Add(accountCredsLifetime),
	}
}

func getInjectedTurnCreds(link string) (user, pass string, urls []string, ok bool) {
	link = strings.TrimSpace(link)
	injectedCredsMu.RLock()
	creds, exists := injectedCredsByLink[link]
	injectedCredsMu.RUnlock()
	if !exists {
		return "", "", nil, false
	}
	if time.Now().After(creds.ExpiresAt) {
		injectedCredsMu.Lock()
		delete(injectedCredsByLink, link)
		injectedCredsMu.Unlock()
		return "", "", nil, false
	}
	return creds.Username, creds.Password, cloneStringSlice(creds.URLs), true
}

func invalidateInjectedTurnCreds(link string) {
	link = strings.TrimSpace(link)
	injectedCredsMu.Lock()
	delete(injectedCredsByLink, link)
	injectedCredsMu.Unlock()
}

func loadVkCredsFile(path string) error {
	path = strings.TrimSpace(path)
	if path == "" {
		return nil
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	var file vkCredsFile
	if err := json.Unmarshal(raw, &file); err != nil {
		return err
	}
	for link, payload := range file.Hashes {
		injectTurnCreds(link, payload.User, payload.Pass, payload.URLs)
	}
	log.Printf("[VK Auth] Loaded %d account TURN credential set(s) from file", len(file.Hashes))
	return nil
}

// handleTurnCredsStdinLine parses
//
//	TURN_CREDS|<hash>|<base64(JSON {"u","p","urls"})>   credentials for one call hash
//	TURN_CREDS|<hash>|error:<reason>                     the app could not get creds for that hash
//	TURN_CREDS|error:<reason>                            legacy: fail every waiter
//
// A rejected or malformed line fails the waiting group at once instead of leaving it to the 5-minute timeout.
func handleTurnCredsStdinLine(line string) {
	line = strings.TrimPrefix(line, "TURN_CREDS|")
	if strings.HasPrefix(line, "error:") {
		deliverCreds("", turnCredsPayload{Err: strings.TrimPrefix(line, "error:")})
		return
	}

	parts := strings.SplitN(line, "|", 2)
	if len(parts) != 2 {
		log.Printf("[VK Auth] TURN_CREDS malformed line")
		return
	}
	link := strings.TrimSpace(parts[0])
	if strings.HasPrefix(parts[1], "error:") {
		log.Printf("[VK Auth] TURN_CREDS error from app for link %s...: %s", shortLink(link), strings.TrimPrefix(parts[1], "error:"))
		deliverCreds(link, turnCredsPayload{Err: strings.TrimPrefix(parts[1], "error:")})
		return
	}
	payload, err := decodeTurnCredsPayload(parts[1])
	if err != nil {
		log.Printf("[VK Auth] TURN_CREDS rejected for link %s...: %v", shortLink(link), err)
		deliverCreds(link, turnCredsPayload{Err: err.Error()})
		return
	}
	injectTurnCreds(link, payload.User, payload.Pass, payload.URLs)
	payload.URLs = cloneStringSlice(turnURLsToAddresses(payload.URLs))
	deliverCreds(link, payload)
	log.Printf("[VK Auth] Account TURN creds received for link %s... (urls=%d)", shortLink(link), len(payload.URLs))
}

func decodeTurnCredsPayload(b64 string) (turnCredsPayload, error) {
	var payload turnCredsPayload
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(b64))
	if err != nil {
		return payload, fmt.Errorf("decode error: %v", err)
	}
	if err := json.Unmarshal(raw, &payload); err != nil {
		return payload, fmt.Errorf("JSON error: %v", err)
	}
	if payload.User == "" || payload.Pass == "" || len(turnURLsToAddresses(payload.URLs)) == 0 {
		return payload, fmt.Errorf("empty fields (user=%t pass=%t urls=%d)", payload.User != "", payload.Pass != "", len(payload.URLs))
	}
	return payload, nil
}

func requestAccountTurnCreds(ctx context.Context, link string, streamID int) (string, string, []string, error) {
	link = strings.TrimSpace(link)
	if u, p, urls, ok := getInjectedTurnCreds(link); ok {
		return u, p, urls, nil
	}

	ch := addCredWaiter(link)
	defer removeCredWaiter(link, ch)
	fmt.Printf("VK_AUTH_REQUIRED|%s\n", link)
	log.Printf("[STREAM %d] [VK Auth] Waiting for account TURN creds (link=%s...)", streamID, shortLink(link))

	waitCtx, cancel := context.WithTimeout(ctx, accountCredsWait)
	defer cancel()

	select {
	case payload := <-ch:
		if payload.Err != "" || payload.User == "" {
			return "", "", nil, fmt.Errorf("VK account TURN creds unavailable for link %s...: %s", shortLink(link), firstNonEmpty(payload.Err, "cancelled"))
		}
		if u, p, urls, ok := getInjectedTurnCreds(link); ok {
			return u, p, urls, nil
		}
		return payload.User, payload.Pass, turnURLsToAddresses(payload.URLs), nil
	case <-waitCtx.Done():
		return "", "", nil, fmt.Errorf("VK account auth timeout: %w", waitCtx.Err())
	}
}

func shortLink(link string) string {
	if len(link) <= 8 {
		return link
	}
	return link[:8]
}

func fetchAccountVkCreds(ctx context.Context, link string, streamID int) (string, string, []string, error) {
	if u, p, urls, ok := getInjectedTurnCreds(link); ok {
		log.Printf("[STREAM %d] [VK Auth] Using injected account creds (urls=%d)", streamID, len(urls))
		return u, p, urls, nil
	}
	return requestAccountTurnCreds(ctx, link, streamID)
}

// redactStdinLine keeps TURN credentials and VK call hashes out of the log.
func redactStdinLine(line string) string {
	if !strings.HasPrefix(line, "TURN_CREDS|") {
		return line
	}
	rest := strings.TrimPrefix(line, "TURN_CREDS|")
	parts := strings.SplitN(rest, "|", 2)
	if len(parts) != 2 {
		return "TURN_CREDS|<redacted>"
	}
	if strings.HasPrefix(parts[1], "error:") {
		return "TURN_CREDS|" + shortLink(strings.TrimSpace(parts[0])) + "...|" + parts[1]
	}
	return fmt.Sprintf("TURN_CREDS|%s...|<%d bytes redacted>", shortLink(strings.TrimSpace(parts[0])), len(parts[1]))
}
