/*
SSTV Decoder

Copyright 2024 Ahmet Inan <xdsopl@gmail.com>

Bitácora 26 (2026): sin la tira de la pantalla («scope»), empieza una imagen también sin cabecera, lleva el ritmo de las líneas (con ruido se
escapan muchos sincronismos, y otros son falsos), cuenta los que llegan y avisa antes de pisar una imagen.
*/

package sstv;

import java.util.ArrayList;
import java.util.Arrays;

class Decoder {

	private final SimpleMovingAverage pulseFilter;
	private final Demodulator demodulator;
	private final int sampleRate;
	private final PixelBuffer pixelBuffer;
	final PixelBuffer imageBuffer;
	private final float[] scanLineBuffer;
	private final float[] scratchBuffer;
	private final int[] last5msSyncPulses;
	private final int[] last9msSyncPulses;
	private final int[] last20msSyncPulses;
	private final int[] last5msScanLines;
	private final int[] last9msScanLines;
	private final int[] last20msScanLines;
	private final float[] last5msFrequencyOffsets;
	private final float[] last9msFrequencyOffsets;
	private final float[] last20msFrequencyOffsets;
	private final float[] visCodeBitFrequencies;
	private final int pulseFilterDelay;
	private final int scanLineMinSamples;
	private final int syncPulseToleranceSamples;
	private final int scanLineToleranceSamples;
	private final int leaderToneSamples;
	private final int leaderToneToleranceSamples;
	private final int transitionSamples;
	private final int visCodeBitSamples;
	private final int visCodeSamples;
	private final ArrayList<Mode> syncPulse5msModes;
	private final ArrayList<Mode> syncPulse9msModes;
	private final ArrayList<Mode> syncPulse20msModes;

	Mode currentMode;
	private boolean lockMode;
	private int currentSample;
	private int leaderBreakIndex;
	private int lastSyncPulseIndex;
	private int currentScanLineSamples;
	private float lastFrequencyOffset;

	/** Empezada con su cabecera (de la primera línea a la última), y los sincronismos que han llegado y los que han faltado desde que empezó. */
	boolean conCabecera;
	int pulsos, sinPulso, seguidosSinPulso, ultimaConPulso;
	/** La media de lo que está corrida la imagen, en hercios. */
	float corrida() { return lastFrequencyOffset * 400; }
	boolean enCurso() { return imageBuffer.line >= 0 && imageBuffer.line < imageBuffer.height; }
	/** Se va a empezar otra: lo que hubiera a medias se pierde si no se recoge ahora. */
	Runnable antesDeEmpezar = () -> { };

	Decoder(int sampleRate, double shift) {
		this.sampleRate = sampleRate;
		imageBuffer = new PixelBuffer(0, 0);
		imageBuffer.line = -1;
		pixelBuffer = new PixelBuffer(800, 2);
		demodulator = new Demodulator(sampleRate, shift);
		double pulseFilterSeconds = 0.0025;
		int pulseFilterSamples = (int) Math.round(pulseFilterSeconds * sampleRate) | 1;
		pulseFilterDelay = (pulseFilterSamples - 1) / 2;
		pulseFilter = new SimpleMovingAverage(pulseFilterSamples);
		double scanLineMaxSeconds = 7;
		int scanLineMaxSamples = (int) Math.round(scanLineMaxSeconds * sampleRate);
		scanLineBuffer = new float[scanLineMaxSamples];
		double scratchBufferSeconds = 1.1;
		int scratchBufferSamples = (int) Math.round(scratchBufferSeconds * sampleRate);
		scratchBuffer = new float[scratchBufferSamples];
		double leaderToneSeconds = 0.3;
		leaderToneSamples = (int) Math.round(leaderToneSeconds * sampleRate);
		double leaderToneToleranceSeconds = leaderToneSeconds * 0.2;
		leaderToneToleranceSamples = (int) Math.round(leaderToneToleranceSeconds * sampleRate);
		double transitionSeconds = 0.0005;
		transitionSamples = (int) Math.round(transitionSeconds * sampleRate);
		double visCodeBitSeconds = 0.03;
		visCodeBitSamples = (int) Math.round(visCodeBitSeconds * sampleRate);
		double visCodeSeconds = 0.3;
		visCodeSamples = (int) Math.round(visCodeSeconds * sampleRate);
		visCodeBitFrequencies = new float[10];
		int scanLineCount = 4;
		last5msScanLines = new int[scanLineCount];
		last9msScanLines = new int[scanLineCount];
		last20msScanLines = new int[scanLineCount];
		int syncPulseCount = scanLineCount + 1;
		last5msSyncPulses = new int[syncPulseCount];
		last9msSyncPulses = new int[syncPulseCount];
		last20msSyncPulses = new int[syncPulseCount];
		last5msFrequencyOffsets = new float[syncPulseCount];
		last9msFrequencyOffsets = new float[syncPulseCount];
		last20msFrequencyOffsets = new float[syncPulseCount];
		double scanLineMinSeconds = 0.05;
		scanLineMinSamples = (int) Math.round(scanLineMinSeconds * sampleRate);
		double syncPulseToleranceSeconds = 0.03;
		syncPulseToleranceSamples = (int) Math.round(syncPulseToleranceSeconds * sampleRate);
		double scanLineToleranceSeconds = 0.001;
		scanLineToleranceSamples = (int) Math.round(scanLineToleranceSeconds * sampleRate);
		Mode robot36 = new Robot_36_Color(sampleRate);
		currentMode = robot36;
		currentScanLineSamples = robot36.getScanLineSamples();
		syncPulse5msModes = new ArrayList<>();
		syncPulse5msModes.add(RGBModes.Wraase_SC2_180(sampleRate));
		syncPulse5msModes.add(RGBModes.Martin("1", 44, 0.146432, sampleRate));
		syncPulse5msModes.add(RGBModes.Martin("2", 40, 0.073216, sampleRate));
		syncPulse9msModes = new ArrayList<>();
		syncPulse9msModes.add(robot36);
		syncPulse9msModes.add(new Robot_72_Color(sampleRate));
		syncPulse9msModes.add(RGBModes.Scottie("1", 60, 0.138240, sampleRate));
		syncPulse9msModes.add(RGBModes.Scottie("2", 56, 0.088064, sampleRate));
		syncPulse9msModes.add(RGBModes.Scottie("DX", 76, 0.3456, sampleRate));
		syncPulse20msModes = new ArrayList<>();
		syncPulse20msModes.add(new PaulDon("50", 93, 320, 256, 0.09152, sampleRate));
		syncPulse20msModes.add(new PaulDon("90", 99, 320, 256, 0.17024, sampleRate));
		syncPulse20msModes.add(new PaulDon("120", 95, 640, 496, 0.1216, sampleRate));
		syncPulse20msModes.add(new PaulDon("160", 98, 512, 400, 0.195584, sampleRate));
		syncPulse20msModes.add(new PaulDon("180", 96, 640, 496, 0.18304, sampleRate));
		syncPulse20msModes.add(new PaulDon("240", 97, 640, 496, 0.24448, sampleRate));
		syncPulse20msModes.add(new PaulDon("290", 94, 800, 616, 0.2288, sampleRate));
	}

	private double scanLineMean(int[] lines) {
		double mean = 0;
		for (int diff : lines)
			mean += diff;
		mean /= lines.length;
		return mean;
	}

	private double scanLineStdDev(int[] lines, double mean) {
		double stdDev = 0;
		for (int diff : lines)
			stdDev += (diff - mean) * (diff - mean);
		stdDev = Math.sqrt(stdDev / lines.length);
		return stdDev;
	}

	private double frequencyOffsetMean(float[] offsets) {
		double mean = 0;
		for (float diff : offsets)
			mean += diff;
		mean /= offsets.length;
		return mean;
	}

	private Mode detectMode(ArrayList<Mode> modes, int line) {
		Mode bestMode = null;
		int bestDist = Integer.MAX_VALUE;
		for (Mode mode : modes) {
			int dist = Math.abs(line - mode.getScanLineSamples());
			if (dist <= scanLineToleranceSamples && dist < bestDist) {
				bestDist = dist;
				bestMode = mode;
			}
		}
		return bestMode;
	}

	private Mode findMode(ArrayList<Mode> modes, int code) {
		for (Mode mode : modes)
			if (mode.getCode() == code)
				return mode;
		return null;
	}

	private Mode findMode(ArrayList<Mode> modes, String name) {
		for (Mode mode : modes)
			if (mode.getName().equals(name))
				return mode;
		return null;
	}

	/** El ritmo: cuánto dura cada línea de verdad (los relojes de los dos ordenadores no van iguales) y la parte de muestra que sobra. */
	private double largo, fraccion;
	private int seguidas;
	/** Llega un sincronismo a mitad de una imagen. Si cae donde tocaba, corrige un poco el ritmo; si no, no se le hace caso. */
	private boolean aSuHora(int index) {
		double esperado = lastSyncPulseIndex + fraccion + largo, e = index - esperado;
		if (Math.abs(e) > 0.004 * sampleRate) return false;
		boolean primeras = ++seguidas < 12;
		largo += (primeras ? 0.08 : 0.02) * e;
		lastFrequencyOffset += 0.2f * (demodulator.frequencyOffset - lastFrequencyOffset);
		line(lastSyncPulseIndex, (int) Math.round(largo), lastFrequencyOffset, true);
		avanza(esperado + (primeras ? 0.5 : 0.25) * e);
		return true;
	}
	private void avanza(double a) {
		lastSyncPulseIndex = (int) Math.round(a);
		fraccion = a - lastSyncPulseIndex;
		shiftSamples(lastSyncPulseIndex + currentMode.getBegin() - sampleRate);      // se guarda un segundo, por si dentro viene la cabecera de otra
	}

	/** Una línea más de la imagen (en algunos modos, dos). */
	private void line(int syncPulseIndex, int scanLineSamples, float frequencyOffset, boolean conPulso) {
		if (!enCurso()) return;
		boolean okay = currentMode.decodeScanLine(pixelBuffer, scratchBuffer, scanLineBuffer, 800, syncPulseIndex, scanLineSamples, frequencyOffset);
		if (conPulso) { ++pulsos; seguidosSinPulso = 0; } else { ++sinPulso; ++seguidosSinPulso; }
		if (okay && imageBuffer.width == pixelBuffer.width) {
			int width = imageBuffer.width;
			for (int row = 0; row < pixelBuffer.height && imageBuffer.line < imageBuffer.height; ++row, ++imageBuffer.line)
				System.arraycopy(pixelBuffer.pixels, row * width, imageBuffer.pixels, imageBuffer.line * width, width);
		}
		if (conPulso) ultimaConPulso = imageBuffer.line;
		if (imageBuffer.line == imageBuffer.height) olvidar();
	}
	/** Al acabar una: que los últimos sincronismos no hagan empezar otra. */
	private void olvidar() {
		for (int[] l : new int[][]{last5msScanLines, last9msScanLines, last20msScanLines}) Arrays.fill(l, 0);
	}
	private void start(Mode mode, boolean header) {
		antesDeEmpezar.run();
		mode.reset();
		imageBuffer.width = mode.getWidth();
		imageBuffer.height = mode.getHeight();
		imageBuffer.pixels = new int[imageBuffer.width * imageBuffer.height];
		imageBuffer.line = 0;
		currentMode = mode;
		conCabecera = header;
		pulsos = sinPulso = seguidosSinPulso = ultimaConPulso = seguidas = 0;
		largo = mode.getScanLineSamples();
		fraccion = 0;
	}
	/** Ya no se quiere la que hay. */
	void dejar() { imageBuffer.line = -1; olvidar(); }
	/** A mano, sin esperar a nada: la línea empieza donde se le diga, y los sincronismos la van poniendo en su sitio. */
	void empezarYa(String name) {
		Mode mode = findMode(name);
		if (mode == null) return;
		start(mode, false);
		currentScanLineSamples = mode.getScanLineSamples();
		lastSyncPulseIndex = currentSample;
	}

	private void adjustSyncPulses(int[] pulses, int shift) {
		for (int i = 0; i < pulses.length; ++i)
			pulses[i] -= shift;
	}

	private void shiftSamples(int shift) {
		if (shift <= 0 || shift > currentSample)
			return;
		currentSample -= shift;
		leaderBreakIndex -= shift;
		lastSyncPulseIndex -= shift;
		adjustSyncPulses(last5msSyncPulses, shift);
		adjustSyncPulses(last9msSyncPulses, shift);
		adjustSyncPulses(last20msSyncPulses, shift);
		System.arraycopy(scanLineBuffer, shift, scanLineBuffer, 0, currentSample);
	}

	private boolean handleHeader() {
		if (leaderBreakIndex < visCodeBitSamples + leaderToneToleranceSamples || currentSample < leaderBreakIndex + leaderToneSamples + leaderToneToleranceSamples + visCodeSamples + visCodeBitSamples)
			return false;
		int breakPulseIndex = leaderBreakIndex;
		leaderBreakIndex = 0;
		float preBreakFreq = 0;
		for (int i = 0; i < leaderToneToleranceSamples; ++i)
			preBreakFreq += scanLineBuffer[breakPulseIndex - visCodeBitSamples - leaderToneToleranceSamples + i];
		float leaderToneFrequency = 1900;
		float centerFrequency = 1900;
		float toleranceFrequency = 50;
		float halfBandWidth = 400;
		preBreakFreq = preBreakFreq * halfBandWidth / leaderToneToleranceSamples + centerFrequency;
		if (Math.abs(preBreakFreq - leaderToneFrequency) > toleranceFrequency)
			return false;
		float leaderFreq = 0;
		for (int i = transitionSamples; i < leaderToneSamples - leaderToneToleranceSamples; ++i)
			leaderFreq += scanLineBuffer[breakPulseIndex + i];
		float leaderFreqOffset = leaderFreq / (leaderToneSamples - transitionSamples - leaderToneToleranceSamples);
		leaderFreq = leaderFreqOffset * halfBandWidth + centerFrequency;
		if (Math.abs(leaderFreq - leaderToneFrequency) > toleranceFrequency)
			return false;
		float stopBitFrequency = 1200;
		float pulseThresholdFrequency = (stopBitFrequency + leaderToneFrequency) / 2;
		float pulseThresholdValue = (pulseThresholdFrequency - centerFrequency) / halfBandWidth;
		int visBeginIndex = breakPulseIndex + leaderToneSamples - leaderToneToleranceSamples;
		int visEndIndex = breakPulseIndex + leaderToneSamples + leaderToneToleranceSamples + visCodeBitSamples;
		for (int i = 0; i < pulseFilter.length; ++i)
			pulseFilter.avg(scanLineBuffer[visBeginIndex++] - leaderFreqOffset);
		while (++visBeginIndex < visEndIndex)
			if (pulseFilter.avg(scanLineBuffer[visBeginIndex] - leaderFreqOffset) < pulseThresholdValue)
				break;
		if (visBeginIndex >= visEndIndex)
			return false;
		visBeginIndex -= pulseFilterDelay;
		visEndIndex = visBeginIndex + visCodeSamples;
		Arrays.fill(visCodeBitFrequencies, 0);
		for (int j = 0; j < 10; ++j)
			for (int i = transitionSamples; i < visCodeBitSamples - transitionSamples; ++i)
				visCodeBitFrequencies[j] += scanLineBuffer[visBeginIndex + visCodeBitSamples * j + i] - leaderFreqOffset;
		for (int i = 0; i < 10; ++i)
			visCodeBitFrequencies[i] = visCodeBitFrequencies[i] * halfBandWidth / (visCodeBitSamples - 2 * transitionSamples) + centerFrequency;
		if (Math.abs(visCodeBitFrequencies[0] - stopBitFrequency) > toleranceFrequency || Math.abs(visCodeBitFrequencies[9] - stopBitFrequency) > toleranceFrequency)
			return false;
		float oneBitFrequency = 1100;
		float zeroBitFrequency = 1300;
		for (int i = 1; i < 9; ++i)
			if (Math.abs(visCodeBitFrequencies[i] - oneBitFrequency) > toleranceFrequency && Math.abs(visCodeBitFrequencies[i] - zeroBitFrequency) > toleranceFrequency)
				return false;
		int visCode = 0;
		for (int i = 0; i < 8; ++i)
			visCode |= (visCodeBitFrequencies[i + 1] < stopBitFrequency ? 1 : 0) << i;
		boolean check = true;
		for (int i = 0; i < 8; ++i)
			check ^= (visCode & 1 << i) != 0;
		visCode &= 127;
		if (!check)
			return false;
		float syncPorchFrequency = 1500;
		float syncPulseFrequency = 1200;
		float syncThresholdFrequency = (syncPulseFrequency + syncPorchFrequency) / 2;
		float syncThresholdValue = (syncThresholdFrequency - centerFrequency) / halfBandWidth;
		int syncPulseIndex = visEndIndex - visCodeBitSamples;
		int syncPulseMaxIndex = visEndIndex + visCodeBitSamples;
		for (int i = 0; i < pulseFilter.length; ++i)
			pulseFilter.avg(scanLineBuffer[syncPulseIndex++] - leaderFreqOffset);
		while (++syncPulseIndex < syncPulseMaxIndex)
			if (pulseFilter.avg(scanLineBuffer[syncPulseIndex] - leaderFreqOffset) > syncThresholdValue)
				break;
		if (syncPulseIndex >= syncPulseMaxIndex)
			return false;
		syncPulseIndex -= pulseFilterDelay;
		Mode mode;
		int[] pulses;
		int[] lines;
		if ((mode = findMode(syncPulse5msModes, visCode)) != null) {
			pulses = last5msSyncPulses;
			lines = last5msScanLines;
		} else if ((mode = findMode(syncPulse9msModes, visCode)) != null) {
			pulses = last9msSyncPulses;
			lines = last9msScanLines;
		} else if ((mode = findMode(syncPulse20msModes, visCode)) != null) {
			pulses = last20msSyncPulses;
			lines = last20msScanLines;
		} else {
			return false;
		}
		if (lockMode && mode != currentMode)
			return false;
		start(mode, true);
		lastSyncPulseIndex = syncPulseIndex + mode.getFirstSyncPulseIndex();
		currentScanLineSamples = mode.getScanLineSamples();
		lastFrequencyOffset = leaderFreqOffset;
		int oldestSyncPulseIndex = lastSyncPulseIndex - (pulses.length - 1) * currentScanLineSamples;
		if (mode.getFirstSyncPulseIndex() > 0)
			oldestSyncPulseIndex -= currentScanLineSamples;
		for (int i = 0; i < pulses.length; ++i)
			pulses[i] = oldestSyncPulseIndex + i * currentScanLineSamples;
		Arrays.fill(lines, currentScanLineSamples);
		shiftSamples(lastSyncPulseIndex + mode.getBegin());
		return true;
	}

	private boolean processSyncPulse(ArrayList<Mode> modes, float[] freqOffs, int[] pulses, int[] lines, int index) {
		for (int i = 1; i < pulses.length; ++i)
			pulses[i - 1] = pulses[i];
		pulses[pulses.length - 1] = index;
		for (int i = 1; i < lines.length; ++i)
			lines[i - 1] = lines[i];
		lines[lines.length - 1] = pulses[pulses.length - 1] - pulses[pulses.length - 2];
		for (int i = 1; i < freqOffs.length; ++i)
			freqOffs[i - 1] = freqOffs[i];
		freqOffs[pulses.length - 1] = demodulator.frequencyOffset;
		if (enCurso() && aSuHora(index))
			return true;
		if (lines[0] == 0)
			return false;
		double mean = scanLineMean(lines);
		int scanLineSamples = (int) Math.round(mean);
		if (scanLineSamples < scanLineMinSamples || scanLineSamples > scratchBuffer.length)
			return false;
		if (scanLineStdDev(lines, mean) > scanLineToleranceSamples)
			return false;
		float frequencyOffset = (float) frequencyOffsetMean(freqOffs);
		if (enCurso()) {
			if (Math.abs(scanLineSamples - currentMode.getScanLineSamples()) > scanLineToleranceSamples)
				return false;
			line(pulses[lines.length - 1], lines[lines.length - 1], frequencyOffset, true);      // el ritmo ha dado un salto (se han perdido unas muestras) y estos ya van seguidos: se coge el suyo
		} else {
			// cinco sincronismos seguidos con la distancia justa de un modo conocido: hay una imagen que ya había empezado
			Mode mode = detectMode(modes, scanLineSamples);
			if (mode == null || lockMode && mode != currentMode)
				return false;
			start(mode, false);
			int endPulse = pulses[0];
			int firstPulse = endPulse - Math.min(8, endPulse / scanLineSamples) * scanLineSamples;      // y un poco de lo de antes, por si se había escapado algún sincronismo
			for (int pulseIndex = firstPulse; pulseIndex < endPulse; pulseIndex += scanLineSamples)
				line(pulseIndex, scanLineSamples, frequencyOffset, false);
			for (int i = 0; i < lines.length; ++i)
				line(pulses[i], lines[i], frequencyOffset, true);
		}
		lastSyncPulseIndex = pulses[pulses.length - 1];
		currentScanLineSamples = scanLineSamples;
		largo = mean;
		fraccion = 0;
		seguidas = 0;
		lastFrequencyOffset = frequencyOffset;
		shiftSamples(lastSyncPulseIndex + currentMode.getBegin());
		return true;
	}

	boolean process(float[] recordBuffer, int channelSelect) {
		boolean syncPulseDetected = demodulator.process(recordBuffer, channelSelect);
		int syncPulseIndex = currentSample + demodulator.syncPulseOffset;
		int channels = channelSelect > 0 ? 2 : 1;
		for (int j = 0; j < recordBuffer.length / channels; ++j) {
			scanLineBuffer[currentSample++] = recordBuffer[j];
			if (currentSample >= scanLineBuffer.length) {
				shiftSamples(currentScanLineSamples);
				syncPulseIndex -= currentScanLineSamples;
			}
		}
		if (syncPulseDetected) {
			switch (demodulator.syncPulseWidth) {
				case FiveMilliSeconds:
					return processSyncPulse(syncPulse5msModes, last5msFrequencyOffsets, last5msSyncPulses, last5msScanLines, syncPulseIndex);
				case NineMilliSeconds:
					leaderBreakIndex = syncPulseIndex;
					return processSyncPulse(syncPulse9msModes, last9msFrequencyOffsets, last9msSyncPulses, last9msScanLines, syncPulseIndex);
				case TwentyMilliSeconds:
					leaderBreakIndex = syncPulseIndex;
					return processSyncPulse(syncPulse20msModes, last20msFrequencyOffsets, last20msSyncPulses, last20msScanLines, syncPulseIndex);
				default:
					return false;
			}
		}
		if (handleHeader())
			return true;
		if (enCurso() && currentSample > lastSyncPulseIndex + largo * 5 / 4) {
			line(lastSyncPulseIndex, (int) Math.round(largo), lastFrequencyOffset, false);
			avanza(lastSyncPulseIndex + fraccion + largo);
			return true;
		}
		if (!enCurso() && currentSample > lastSyncPulseIndex + (currentScanLineSamples * 5) / 4) {
			lastSyncPulseIndex += currentScanLineSamples;
			return true;
		}
		return false;
	}

	private Mode findMode(String name) {
		Mode mode = findMode(syncPulse5msModes, name);
		if (mode == null)
			mode = findMode(syncPulse9msModes, name);
		if (mode == null)
			mode = findMode(syncPulse20msModes, name);
		return mode;
	}
	/** Solo ese modo; null = el que sea. */
	void setMode(String name) {
		Mode mode = name == null ? null : findMode(name);
		lockMode = mode != null;
		if (mode == null) return;
		if (mode != currentMode) imageBuffer.line = -1;
		currentMode = mode;
		currentScanLineSamples = mode.getScanLineSamples();
	}
}
