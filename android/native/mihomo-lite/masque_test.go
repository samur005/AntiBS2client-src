package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"encoding/base64"
	"testing"
)

// The JSON the app writes (MihomoConfigBuilder "masque") must build a mihomo outbound; synthetic keys, no network.
func TestMasqueOutboundFromAppMapping(t *testing.T) {
	cli, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	srv, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	privDER, _ := x509.MarshalECPrivateKey(cli)
	pubDER, _ := x509.MarshalPKIXPublicKey(&srv.PublicKey)
	for _, network := range []string{"", "h2", "h3-l4proxy"} {
		m := map[string]any{
			"name": "mq", "type": "masque", "server": "203.0.113.10", "port": 443,
			"private-key": base64.StdEncoding.EncodeToString(privDER),
			"public-key":  base64.StdEncoding.EncodeToString(pubDER),
			"ip":          "172.16.0.2", "ipv6": "2001:db8::2", "mtu": 1280, "udp": network != "h3-l4proxy",
		}
		if network != "" {
			m["network"] = network
		}
		d, err := newMihomoDialer(m)
		if err != nil {
			t.Fatalf("network=%q: %v", network, err)
		}
		if got := d.p.SupportUDP(); got != (network != "h3-l4proxy") {
			t.Fatalf("network=%q udp=%v", network, got)
		}
		_ = d.Close()
	}
	if _, err := newMihomoDialer(map[string]any{"type": "masque", "server": "203.0.113.10", "port": 443, "private-key": "bad", "public-key": "bad"}); err == nil {
		t.Fatal("bad keys accepted")
	}
}
