package albums

import (
	"time"

	"golang.org/x/sys/unix"
)

// created is when the folder was made. It is zero on a kernel or file system that does not tell (statx, Linux 4.11).
func created(dir string) time.Time {
	var st unix.Statx_t
	if err := unix.Statx(unix.AT_FDCWD, dir, unix.AT_SYMLINK_NOFOLLOW, unix.STATX_BTIME, &st); err != nil || st.Mask&unix.STATX_BTIME == 0 {
		return time.Time{}
	}
	return time.Unix(st.Btime.Sec, int64(st.Btime.Nsec))
}
