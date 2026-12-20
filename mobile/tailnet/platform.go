package tailnet

import (
	"encoding/json"
	"net"
	"tailscale.com/net/netmon"
)

type iface struct { Name string; Index int; MTU int; Addresses []string; Loopback bool }

func configurePlatform(p Platform) {
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface,error) {
		var rows []iface
		if err:=json.Unmarshal([]byte(p.Interfaces()),&rows);err!=nil{return nil,err}
		out:=make([]netmon.Interface,0,len(rows))
		for _,r:=range rows {
			flags:=net.FlagUp|net.FlagRunning
			if r.Loopback{flags|=net.FlagLoopback}
			var addresses []net.Addr
			for _,a:=range r.Addresses{ip,network,err:=net.ParseCIDR(a);if err==nil{network.IP=ip;addresses=append(addresses,network)}}
			out=append(out,netmon.Interface{Interface:&net.Interface{Name:r.Name,Index:r.Index,MTU:r.MTU,Flags:flags},AltAddrs:addresses})
		}
		return out,nil
	})
	bindPlatform(p)
}
