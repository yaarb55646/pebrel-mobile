package tailnet

import "testing"

func TestTargetBoundary(t *testing.T) {
	for _,host:=range []string{"100.64.0.1","100.127.255.254"}{if !allowedTarget(host,443){t.Fatal(host)}}
	for _,host:=range []string{"127.0.0.1","100.63.255.255","100.128.0.1","192.168.1.1","example.com","::1"}{if allowedTarget(host,443){t.Fatal(host)}}
	if allowedTarget("100.64.0.1",0)||allowedTarget("100.64.0.1",65536){t.Fatal("port")}
}
