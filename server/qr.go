package main

import (
	"strings"

	"rsc.io/qr"
)

const quietZone = 4

// terminalQR paints the squares as background colour where it can: many terminals leave a gap between lines that
// block characters do not cover, and the stripes stop a phone from reading the code.
func terminalQR(text string) (string, error) {
	code, err := qr.Encode(text, qr.L)
	if err != nil {
		return "", err
	}
	const reset = "\x1b[0m"
	cells := map[[2]bool]string{
		{false, false}: "\x1b[30;107m ",
		{true, true}:   "\x1b[97;40m ",
		{false, true}:  "\x1b[30;107m▄",
		{true, false}:  "\x1b[97;40m▄",
	}
	var out strings.Builder
	for y := -quietZone; y < code.Size+quietZone; y += 2 {
		for x := -quietZone; x < code.Size+quietZone; x++ {
			out.WriteString(cells[[2]bool{code.Black(x, y), code.Black(x, y+1)}])
		}
		out.WriteString(reset + "\n")
	}
	return out.String(), nil
}
