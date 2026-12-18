package core

import "time"

type Account interface {
	Login(username, password string) error
	GetAllWeights() ([]*Weight, error)
}

type AccountWithToken interface {
	Account
	LoginWithToken(token string) error
	Token() string
}

type AccountWithFilter interface {
	GetFilterWeights(name string) ([]*Weight, error)
}

type AccountWithAddWeights interface {
	AddWeights(weights []*Weight) error
	DeleteWeight(weight *Weight) error
	Equal(a, b *Weight) bool
}

// AccountWithSince can limit loading to recent data, to keep requests low
type AccountWithSince interface {
	SetSince(since time.Time)
}
