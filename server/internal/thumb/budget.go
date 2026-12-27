package thumb

import "sync"

// pixelBudget is how many pixels may be decoded at the same time, by everything in the server together: thumbnails, the
// making of them ahead of time, and the reading for faces. One picture of the largest size can always be decoded.
const pixelBudget = maxPixels

var (
	budgetMu   sync.Mutex
	budgetFree = sync.NewCond(&budgetMu)
	budgetUsed int64
)

// Reserve waits until a picture of that many pixels may be decoded, and returns what gives the room back.
func Reserve(pixels int64) func() {
	n := min(max(pixels, 1), pixelBudget)
	budgetMu.Lock()
	for budgetUsed+n > pixelBudget {
		budgetFree.Wait()
	}
	budgetUsed += n
	budgetMu.Unlock()
	var once sync.Once
	return func() {
		once.Do(func() {
			budgetMu.Lock()
			budgetUsed -= n
			budgetMu.Unlock()
			budgetFree.Broadcast()
		})
	}
}
