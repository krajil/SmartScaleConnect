package xiaomi

import (
	"testing"
	"time"

	"github.com/AlexxIT/SmartScaleConnect/pkg/core"
	"github.com/stretchr/testify/require"
)

func TestNewUploadRecord(t *testing.T) {
	loc := time.FixedZone("CET", 3600)
	w := &core.Weight{Date: time.Unix(1732550224, 0).In(loc), Weight: 69.8, BodyFat: 19.6}

	r, err := newUploadRecord(w)
	require.NoError(t, err)
	require.Equal(t, "xiaomiwear_app_manually", r.Sid)
	require.Equal(t, "weight", r.Key)
	require.Equal(t, int64(1732550224), r.Time)
	require.Equal(t, 3600, r.ZoneOffset)
	require.Equal(t, `{"weight":69.8,"time":1732550224,"timezone":4,"body_fat_rate":19.6}`, r.Value)
}
