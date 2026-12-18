package xiaomi

import (
	"encoding/json"
	"errors"
	"log"
	"math"

	"github.com/AlexxIT/SmartScaleConnect/pkg/core"
)

// Upload format of Mi Fitness "manually added" weight records.
// Endpoint and payload shape mirror the official app (FitnessDataRequest.uploadFitnessData)
// as documented by other open-source projects (BandBridge, better-mi-fitness-sync).

const (
	manualSid     = "xiaomiwear_app_manually"
	manualPhoneID = "xiaomiwear_app_manually"
)

type uploadRecord struct {
	Sid        string `json:"sid"`
	Key        string `json:"key"`
	Time       int64  `json:"time"`
	Value      string `json:"value"`
	ZoneOffset int    `json:"zone_offset"`
	ZoneName   string `json:"zone_name"`
}

type uploadValue struct {
	Weight   float32 `json:"weight"`
	Time     int64   `json:"time"`
	Timezone int     `json:"timezone"` // in 15 minutes

	// Body composition uses the same names as records from Mi Fitness scales.
	// Not confirmed that the app shows them for manual records.
	BMI                float32 `json:"bmi,omitempty"`
	BodyFatRate        float32 `json:"body_fat_rate,omitempty"`
	MoistureRate       float32 `json:"moisture_rate,omitempty"`
	BoneMass           float32 `json:"bone_mass,omitempty"`
	BodyAge            int     `json:"body_age,omitempty"`
	MuscleMass         float32 `json:"muscle_mass,omitempty"`
	ProteinMass        float32 `json:"protein_mass,omitempty"`
	VisceralFat        int     `json:"visceral_fat,omitempty"`
	BasalMetabolism    int     `json:"basal_metabolism,omitempty"`
	BodyScore          int     `json:"body_score,omitempty"`
	BPM                int     `json:"bpm,omitempty"`
	SkeletalMuscleMass float32 `json:"skeletal_muscle_mass,omitempty"`
}

// SetRegion selects the Mi Fitness server for uploads ("" or "cn" for China).
func (c *Client) SetRegion(region string) {
	c.region = region
}

func (c *Client) AddWeights(weights []*core.Weight) error {
	if c.sid != AppMiFitness {
		return errors.New("xiaomi: upload is only supported for Mi Fitness")
	}

	baseURL := MiFitnessURL(c.region)
	if baseURL == "" {
		return errors.New("xiaomi: unsupported region: " + c.region)
	}

	// the official app uploads up to 60 fitness records per request
	for len(weights) > 0 {
		n := min(len(weights), 60)

		records := make([]uploadRecord, 0, n)
		for _, w := range weights[:n] {
			r, err := newUploadRecord(w)
			if err != nil {
				return err
			}
			records = append(records, r)
		}

		params, err := json.Marshal(map[string]any{
			"phone_id":  manualPhoneID,
			"data_list": records,
		})
		if err != nil {
			return err
		}

		res, err := c.Request(baseURL, "/app/v1/data/up_fitness_data", string(params), nil)
		if err != nil {
			return err
		}
		log.Printf("mifitness: uploaded %d weighings, server response: %s\n", n, res)

		weights = weights[n:]
	}

	return nil
}

func newUploadRecord(w *core.Weight) (uploadRecord, error) {
	ts := w.Date.Unix()
	_, offset := w.Date.Zone()

	value, err := json.Marshal(uploadValue{
		Weight:   w.Weight,
		Time:     ts,
		Timezone: offset / 900,

		BMI:                w.BMI,
		BodyFatRate:        w.BodyFat,
		MoistureRate:       w.BodyWater,
		BoneMass:           w.BoneMass,
		BodyAge:            w.MetabolicAge,
		MuscleMass:         w.MuscleMass,
		ProteinMass:        w.ProteinMass,
		VisceralFat:        w.VisceralFat,
		BasalMetabolism:    w.BasalMetabolism,
		BodyScore:          w.BodyScore,
		BPM:                w.HeartRate,
		SkeletalMuscleMass: w.SkeletalMuscleMass,
	})
	if err != nil {
		return uploadRecord{}, err
	}

	return uploadRecord{
		Sid:        manualSid,
		Key:        "weight",
		Time:       ts,
		Value:      string(value),
		ZoneOffset: offset,
	}, nil
}

// DeleteWeight is not implemented yet: the delete endpoint (/app/v1/data/delete_fitness_data)
// is known, but its payload is not confirmed.
func (c *Client) DeleteWeight(weight *core.Weight) error {
	return errors.New("xiaomi: changing or deleting existing Mi Fitness records is not supported yet")
}

func (c *Client) Equal(w1, w2 *core.Weight) bool {
	return equalFloat(w1.Weight, w2.Weight) &&
		equalFloat(w1.BMI, w2.BMI) &&
		equalFloat(w1.BodyFat, w2.BodyFat)
}

func equalFloat(f1, f2 float32) bool {
	return math.Abs(float64(f1-f2)) < 0.05
}
