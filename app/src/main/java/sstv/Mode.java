/*
Mode interface

Copyright 2024 Ahmet Inan <xdsopl@gmail.com>
*/

package sstv;

interface Mode {
	String getName();

	int getCode();

	int getWidth();

	int getHeight();

	int getBegin();

	int getFirstSyncPulseIndex();

	int getScanLineSamples();

	void reset();

	boolean decodeScanLine(PixelBuffer pixelBuffer, float[] scratchBuffer, float[] scanLineBuffer, int scopeBufferWidth, int syncPulseIndex, int scanLineSamples, float frequencyOffset);
}
