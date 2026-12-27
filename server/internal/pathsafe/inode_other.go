//go:build !unix

package pathsafe

import "io/fs"

func inode(fs.FileInfo) uint64 { return 0 }
