package tailnet

import "tailscale.com/net/netns"

func bindPlatform(p Platform) { netns.SetAndroidBindToNetworkFunc(p.Bind) }
