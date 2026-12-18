package internal

import (
	"errors"
	"time"

	"github.com/AlexxIT/SmartScaleConnect/pkg/core"
	"github.com/AlexxIT/SmartScaleConnect/pkg/garmin"
	"github.com/AlexxIT/SmartScaleConnect/pkg/picooc"
	"github.com/AlexxIT/SmartScaleConnect/pkg/tanita"
	"github.com/AlexxIT/SmartScaleConnect/pkg/xiaomi"
	"github.com/AlexxIT/SmartScaleConnect/pkg/zepp"
)

const (
	AccGarmin     = "garmin"
	AccMiFitness  = "mifitness"
	AccPicooc     = "picooc"
	AccTanita     = "tanita"
	AccXiaomi     = "xiaomi"
	AccXiaomiHome = "xiaomihome"
	AccZeppXiaomi = "zepp/xiaomi"
)

var accounts map[string]core.Account
var cacheTS time.Time

func GetAccount(fields []string) (core.Account, error) {
	// Clean accounts every 23 hours, because there is no logic for token expiration.
	if now := time.Now(); now.After(cacheTS) {
		accounts = map[string]core.Account{}
		cacheTS = now.Add(23 * time.Hour)
	}

	key := fields[0] + ":" + fields[1]
	account, ok := accounts[key]
	if !ok {
		var err error
		if account, err = getAccount(fields, key); err != nil {
			return nil, err
		}
		accounts[key] = account
	}

	if acc, ok := account.(core.AccountWithSince); ok {
		acc.SetSince(Since)
	}

	return account, nil
}

func getAccount(fields []string, key string) (core.Account, error) {
	var acc core.Account

	switch fields[0] {
	case AccGarmin:
		acc = garmin.NewClient()
	case AccPicooc:
		acc = picooc.NewClient()
	case AccTanita:
		acc = tanita.NewClient()
	case AccXiaomi, AccMiFitness:
		acc = xiaomi.NewClient(xiaomi.AppMiFitness)
	case AccXiaomiHome:
		acc = xiaomi.NewClient(xiaomi.AppXiaomiHome)
	case AccZeppXiaomi:
		acc = zepp.NewClient()
	default:
		return nil, errors.New("unsupported type: " + fields[0])
	}

	if acc, ok := acc.(core.AccountWithToken); ok {
		if token := LoadToken(key); token != "" {
			if err := acc.LoginWithToken(token); err == nil {
				return acc, nil
			}
		}
	}

	if err := acc.Login(fields[1], fields[2]); err != nil {
		return nil, err
	}

	if acc, ok := acc.(core.AccountWithToken); ok {
		SaveToken(key, acc.Token())
	}

	return acc, nil
}
