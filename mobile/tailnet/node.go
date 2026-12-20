// Package tailnet embeds an app-private Tailscale node; it never creates a VPN.
package tailnet

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"strconv"
	"sync"
	"time"

	"tailscale.com/tsnet"
)

// Platform supplies real Android interfaces and binds only native outbound FDs.
type Platform interface {
	Interfaces() string
	Bind(fd int) error
}

// Node owns one identity, its bounded local forwards and all accepted sockets.
type Node struct {
	mu sync.Mutex
	srv *tsnet.Server
	ctx context.Context
	cancel context.CancelFunc
	forwards map[string]net.Listener
	connections map[net.Conn]bool
	closed bool
}

// NewNode starts a node with state inside the app's no-backup private directory.
func NewNode(directory string, platform Platform) (*Node, error) {
	if directory == "" || platform == nil { return nil, errors.New("invalid configuration") }
	for _, d := range []string{directory, filepath.Join(directory,"logs"), filepath.Join(directory,"tmp")} {
		if err := os.MkdirAll(d,0700); err != nil { return nil, err }
	}
	os.Setenv("TS_LOGS_DIR",filepath.Join(directory,"logs"))
	os.Setenv("TMPDIR",filepath.Join(directory,"tmp"))
	os.Setenv("TS_NO_LOGS_NO_SUPPORT","1")
	configurePlatform(platform)
	ctx,cancel := context.WithCancel(context.Background())
	n := &Node{ctx:ctx,cancel:cancel,forwards:map[string]net.Listener{},connections:map[net.Conn]bool{}}
	n.srv = &tsnet.Server{Dir:directory,Hostname:"pebrel-android",Logf:func(string,...any){},UserLogf:func(string,...any){}}
	if err := n.srv.Start(); err != nil { cancel(); return nil,err }
	return n,nil
}

// Status returns only the state, login URL and IPs; never node keys or peers.
func (n *Node) Status() string {
	n.mu.Lock(); closed:=n.closed; n.mu.Unlock()
	if closed { return `{"state":"stopped"}` }
	lc,err := n.srv.LocalClient()
	if err != nil { return `{"state":"error"}` }
	ctx,cancel:=context.WithTimeout(n.ctx,3*time.Second);defer cancel()
	st,err:=lc.Status(ctx)
	if err != nil { return `{"state":"error"}` }
	state:="starting"
	if st.BackendState=="Running" { state="running" } else if st.AuthURL!="" { state="login" }
	data,_:=json.Marshal(map[string]any{"state":state,"loginUrl":st.AuthURL,"ips":st.TailscaleIPs})
	return string(data)
}

func allowedTarget(host string, port int) bool {
	ip,err:=netip.ParseAddr(host)
	return err==nil && netip.MustParsePrefix("100.64.0.0/10").Contains(ip) && port>0 && port<=65535
}

// Forward returns a loopback port for one exact tailnet TCP destination.
// TLS and peer authentication remain end to end in the Android caller.
func (n *Node) Forward(host string, port int) (int,error) {
	if !allowedTarget(host,port) { return 0,errors.New("invalid tailnet target") }
	target:=net.JoinHostPort(host,strconv.Itoa(port))
	n.mu.Lock();defer n.mu.Unlock()
	if n.closed { return 0,errors.New("node stopped") }
	if ln:=n.forwards[target];ln!=nil { return ln.Addr().(*net.TCPAddr).Port,nil }
	if len(n.forwards)>=32 { return 0,errors.New("forward limit") }
	ln,err:=net.Listen("tcp4","127.0.0.1:0");if err!=nil{return 0,err}
	n.forwards[target]=ln
	go n.accept(ln,target)
	return ln.Addr().(*net.TCPAddr).Port,nil
}

func (n *Node) track(c net.Conn) bool {
	n.mu.Lock();defer n.mu.Unlock()
	if n.closed || len(n.connections)>=64 { c.Close(); return false }
	n.connections[c]=true;return true
}
func (n *Node) release(c net.Conn) { c.Close();n.mu.Lock();delete(n.connections,c);n.mu.Unlock() }
func (n *Node) accept(ln net.Listener,target string) {
	for {
		c,err:=ln.Accept();if err!=nil{return}
		if n.track(c) {go n.pump(c,target)}
	}
}
func (n *Node) pump(local net.Conn,target string) {
	defer n.release(local)
	ctx,cancel:=context.WithTimeout(n.ctx,15*time.Second)
	remote,err:=n.srv.Dial(ctx,"tcp",target);cancel()
	if err!=nil{return};if !n.track(remote){return};defer n.release(remote)
	done:=make(chan struct{})
	go func(){io.Copy(remote,local);remote.Close();close(done)}()
	io.Copy(local,remote);local.Close();<-done
}

// Stop is synchronous; callers must run it off the Android main thread.
func (n *Node) Stop() {
	n.mu.Lock()
	if n.closed {n.mu.Unlock();return};n.closed=true;n.cancel()
	for _,ln:=range n.forwards{ln.Close()}
	for c:=range n.connections{c.Close()}
	n.mu.Unlock()
	n.srv.Close()
}
