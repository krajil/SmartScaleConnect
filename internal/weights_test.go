package internal

import (
	"testing"
	"time"

	"github.com/AlexxIT/SmartScaleConnect/pkg/core"
	"github.com/stretchr/testify/require"
)

func TestHasNear(t *testing.T) {
	t0 := time.Date(2026, 12, 1, 8, 0, 0, 0, time.UTC)
	dst := []*core.Weight{{Date: t0, Weight: 90}}

	SkipNear = 0
	require.False(t, hasNear(dst, &core.Weight{Date: t0.Add(time.Minute)}))

	SkipNear = 30 * time.Minute
	defer func() { SkipNear = 0 }()
	require.True(t, hasNear(dst, &core.Weight{Date: t0.Add(-29 * time.Minute)}))
	require.True(t, hasNear(dst, &core.Weight{Date: t0.Add(30 * time.Minute)}))
	require.False(t, hasNear(dst, &core.Weight{Date: t0.Add(31 * time.Minute)}))
}
