package internal

import (
	"encoding/json"
	"os"
	"time"
)

const stateName = "scaleconnect_state.json"

// overlap re-checks some time before the last sync, because weighings
// may reach the cloud later than they were measured
const overlap = 48 * time.Hour

// LastSync returns the time to load data from for an incremental sync.
// Zero time means the first sync, load all data.
func LastSync(name string) time.Time {
	state := loadState()
	ts, ok := state[name]
	if !ok {
		return time.Time{}
	}
	return ts.Add(-overlap)
}

// SaveSync remembers the start time of a successful sync.
func SaveSync(name string, ts time.Time) error {
	state := loadState()
	state[name] = ts
	data, err := json.MarshalIndent(state, "", "  ")
	if err != nil {
		return err
	}
	return os.WriteFile(stateName, data, 0600)
}

func loadState() map[string]time.Time {
	state := map[string]time.Time{}
	if data, err := os.ReadFile(stateName); err == nil {
		_ = json.Unmarshal(data, &state)
	}
	return state
}
