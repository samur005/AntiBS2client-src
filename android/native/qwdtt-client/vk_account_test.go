package main

import (
	"context"
	"encoding/base64"
	"strings"
	"testing"
	"time"
)

// Same shape the Android app writes (VkAccountTurn.encodeStdin), all values synthetic.
func stdinLine(hash, json string) string {
	return "TURN_CREDS|" + hash + "|" + base64.StdEncoding.EncodeToString([]byte(json))
}

func TestTurnCredsCanonicalAndLongNames(t *testing.T) {
	for _, js := range []string{
		`{"u":"user1","p":"pass1","urls":["turn:203.0.113.5:19302","turn:203.0.113.5:19302"]}`,
		`{"user":"user1","pass":"pass1","urls":["turn:203.0.113.5:19302"]}`,
		`{"username":"user1","credential":"pass1","urls":["turn:203.0.113.5:19302?transport=udp"]}`,
	} {
		p, err := decodeTurnCredsPayload(base64.StdEncoding.EncodeToString([]byte(js)))
		if err != nil || p.User != "user1" || p.Pass != "pass1" {
			t.Fatalf("%s -> %+v %v", js, p, err)
		}
		if got := turnURLsToAddresses(p.URLs); len(got) == 0 || got[0] != "203.0.113.5:19302" {
			t.Fatalf("addresses %v", got)
		}
	}
}

func TestTurnCredsEmptyFieldsFailFast(t *testing.T) {
	const hash = "synthhashfixture1"
	invalidateInjectedTurnCreds(hash)
	ch := addCredWaiter(hash)
	defer removeCredWaiter(hash, ch)
	handleTurnCredsStdinLine(stdinLine(hash, `{"u":"","p":"x","urls":[]}`))
	select {
	case p := <-ch:
		if !strings.Contains(p.Err, "empty fields") {
			t.Fatalf("err = %q", p.Err)
		}
	case <-time.After(time.Second):
		t.Fatal("waiter was not released on a rejected line")
	}
}

func TestRequestAccountTurnCredsPerHash(t *testing.T) {
	const a, b = "synthhashAAAAAAA", "synthhashBBBBBBB"
	invalidateInjectedTurnCreds(a)
	invalidateInjectedTurnCreds(b)
	type res struct {
		u   string
		err error
	}
	resB := make(chan res, 1)
	go func() {
		u, _, _, err := requestAccountTurnCreds(context.Background(), b, 1)
		resB <- res{u, err}
	}()
	time.Sleep(50 * time.Millisecond)
	// a reply for hash A must not be consumed by the group waiting for B
	handleTurnCredsStdinLine(stdinLine(a, `{"u":"ua","p":"pa","urls":["turn:203.0.113.5:19302"]}`))
	select {
	case r := <-resB:
		t.Fatalf("B got a result meant for A: %+v", r)
	case <-time.After(150 * time.Millisecond):
	}
	handleTurnCredsStdinLine("TURN_CREDS|" + b + "|error:join")
	r := <-resB
	if r.err == nil || !strings.Contains(r.err.Error(), "join") {
		t.Fatalf("want fast error, got %+v", r)
	}
	if u, _, _, ok := getInjectedTurnCreds(a); !ok || u != "ua" {
		t.Fatal("creds for A were not cached")
	}
	invalidateInjectedTurnCreds(a)
}

func TestRedactStdinLine(t *testing.T) {
	line := stdinLine("Lgw0hKZsFullHashValue", `{"u":"secretuser","p":"secretpass","urls":["turn:203.0.113.5:19302"]}`)
	out := redactStdinLine(line)
	for _, bad := range []string{"secret", "FullHashValue", "eyJ"} {
		if strings.Contains(out, bad) {
			t.Fatalf("leaked %q in %q", bad, out)
		}
	}
	if !strings.HasPrefix(out, "TURN_CREDS|Lgw0hKZs...|") {
		t.Fatal(out)
	}
	if redactStdinLine("STOP") != "STOP" {
		t.Fatal("non-creds line changed")
	}
}

func TestMaxModeUsesInjectedCreds(t *testing.T) {
	previous := getVkAuthMode()
	defer setVkAuthMode(previous)
	for mode, want := range map[string]bool{"max": true, "account": true, "teams": false, "anonymous": false} {
		setVkAuthMode(mode)
		if got := usesInjectedCreds(); got != want {
			t.Errorf("usesInjectedCreds(%s) = %v, want %v", mode, got, want)
		}
	}
}
