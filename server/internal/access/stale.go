package access

import "context"

type staleKey struct{}

// AllowStale says that this request only reads, so that a right that DSM confirmed a short while ago may be used while it
// is asked for again behind the request. A request that changes something never carries it.
func AllowStale(ctx context.Context) context.Context { return context.WithValue(ctx, staleKey{}, true) }

// StaleAllowed says whether AllowStale was called for this context.
func StaleAllowed(ctx context.Context) bool { ok, _ := ctx.Value(staleKey{}).(bool); return ok }
