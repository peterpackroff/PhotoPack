//go:build !linux

package albums

import "time"

// created is when the folder was made; only the Linux build asks.
func created(string) time.Time { return time.Time{} }
