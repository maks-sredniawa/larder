package main

import (
	"strings"

	"rsc.io/qr"
)

const quietZone = 2

func terminalQR(text string) (string, error) {
	code, err := qr.Encode(text, qr.L)
	if err != nil {
		return "", err
	}
	const blackOnWhite, reset = "\x1b[30;107m", "\x1b[0m"
	glyphs := map[[2]bool]string{
		{false, false}: " ", {true, false}: "▀", {false, true}: "▄", {true, true}: "█",
	}
	var out strings.Builder
	for y := -quietZone; y < code.Size+quietZone; y += 2 {
		out.WriteString(blackOnWhite)
		for x := -quietZone; x < code.Size+quietZone; x++ {
			out.WriteString(glyphs[[2]bool{code.Black(x, y), code.Black(x, y+1)}])
		}
		out.WriteString(reset + "\n")
	}
	return out.String(), nil
}
