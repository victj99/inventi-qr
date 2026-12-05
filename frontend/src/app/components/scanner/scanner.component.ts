import {
  AfterViewInit,
  Component,
  ElementRef,
  input,
  OnDestroy,
  OnInit,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Html5Qrcode, Html5QrcodeSupportedFormats } from 'html5-qrcode';
import { IconComponent } from '../icon/icon.component';

export interface ScannerFeedback {
  text: string;
  tone: 'ok' | 'warn' | 'info';
}

@Component({
  selector: 'qr-scanner',
  standalone: true,
  imports: [IconComponent, FormsModule],
  templateUrl: './scanner.component.html',
  styleUrl: './scanner.component.css',
})
export class ScannerComponent implements OnInit, AfterViewInit, OnDestroy {
  continuous = input(false);
  feedback = input<ScannerFeedback | null>(null);
  progress = input('');

  decoded = output<string>();
  dismissed = output<void>();
  dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  continuousMode = signal(false);
  running = signal(false);
  busy = signal(false);
  message = signal('');
  cameras = signal<{ id: string; label: string }[]>([]);
  cameraId = signal('');
  torchSupported = signal(false);
  torchOn = signal(false);

  private reader?: Html5Qrcode;
  private alive = true;
  private handled = false;
  private lastSeen = new Map<string, number>();

  ngOnInit() {
    this.continuousMode.set(this.continuous());
  }

  ngAfterViewInit() {
    this.dialog().nativeElement.showModal();
  }

  async start() {
    this.busy.set(true);
    this.message.set('');
    this.running.set(true);
    this.torchSupported.set(false);
    this.torchOn.set(false);
    try {
      const cameras = await Html5Qrcode.getCameras();
      if (!this.alive) return;
      this.cameras.set(cameras);
      if (!cameras.length) throw Error('Sin cámara');
      if (!this.cameraId()) this.cameraId.set(await this.pickDefaultCamera(cameras));
      this.reader ??= new Html5Qrcode('qr-reader', {
        formatsToSupport: [Html5QrcodeSupportedFormats.QR_CODE],
        verbose: false,
      });
      this.handled = false;
      this.lastSeen.clear();
      await this.reader.start(
        this.cameraId(),
        { fps: 8, qrbox: { width: 220, height: 220 } },
        (text) => this.onScan(text),
        () => {},
      );
      if (!this.alive) {
        await this.reader.stop();
        return;
      }
      try {
        const caps = this.reader.getRunningTrackCameraCapabilities();
        this.torchSupported.set(!!caps?.torchFeature()?.isSupported());
      } catch {
        this.torchSupported.set(false);
      }
    } catch {
      if (this.alive) {
        this.running.set(false);
        this.message.set('Sin acceso a la cámara. Revisa el permiso o carga una imagen QR.');
      }
    } finally {
      if (this.alive) this.busy.set(false);
    }
  }

  /** En teléfonos/tablets por defecto usamos la cámara trasera. */
  private isTouchDevice(): boolean {
    if (typeof window === 'undefined') return false;
    if (/Android|iPhone|iPad|iPod|Mobile|Opera Mini/i.test(navigator.userAgent || '')) return true;
    return !!window.matchMedia?.('(pointer: coarse)').matches;
  }

  private async pickDefaultCamera(cameras: { id: string; label: string }[]): Promise<string> {
    if (cameras.length < 2 || !this.isTouchDevice()) return cameras[0].id;

    const rearByLabel = cameras.find(
      (c) => /back|rear|trasera|trasero|environment|posterior/i.test(c.label) && !/front|frontal|selfie/i.test(c.label),
    );
    if (rearByLabel) return rearByLabel.id;

    // Sin etiqueta clara: preguntamos al navegador por la cámara "environment"
    // y usamos su deviceId real si coincide con la lista.
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: 'environment' } } });
      const track = stream.getVideoTracks()[0];
      const deviceId = track?.getSettings?.().deviceId ?? '';
      stream.getTracks().forEach((t) => t.stop());
      const rear = cameras.find((c) => c.id === deviceId);
      if (rear) return rear.id;
    } catch {
      /* sin permiso o API no soportada: seguimos con la primera */
    }

    return cameras[0].id;
  }

  private onScan(text: string) {
    if (this.continuousMode()) {
      const ahora = Date.now();
      const ultimo = this.lastSeen.get(text) ?? 0;
      if (ahora - ultimo < 2200) return;
      this.lastSeen.set(text, ahora);
      this.playBeep();
      try {
        navigator.vibrate?.(55);
      } catch {
        /* sin vibración en navegador */
      }
      this.decoded.emit(text);
      return;
    }
    if (!this.handled) {
      this.handled = true;
      this.playBeep();
      this.decoded.emit(text);
    }
  }

  private playBeep() {
    try {
      const Ctx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
      if (!Ctx) return;
      const ctx = new Ctx();
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = 'sine';
      osc.frequency.value = 880;
      gain.gain.value = 0.08;
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start();
      osc.stop(ctx.currentTime + 0.09);
      osc.onended = () => void ctx.close().catch(() => {});
    } catch {
      /* audio opcional */
    }
  }

  async toggleTorch() {
    if (!this.reader?.isScanning || !this.torchSupported()) return;
    try {
      const next = !this.torchOn();
      await this.reader.getRunningTrackCameraCapabilities().torchFeature().apply(next);
      this.torchOn.set(next);
    } catch {
      /* linterna no disponible */
    }
  }

  async stop() {
    this.running.set(false);
    this.torchSupported.set(false);
    this.torchOn.set(false);
    if (this.reader?.isScanning) {
      try {
        await this.reader.stop();
      } catch {}
    }
  }

  async changeCamera(id: string) {
    await this.stop();
    this.cameraId.set(id);
    await this.start();
  }

  async readImage(event: Event) {
    const inputEl = event.target as HTMLInputElement;
    const file = inputEl.files?.[0];
    if (!file) return;
    this.busy.set(true);
    this.message.set('');
    try {
      await this.stop();
      this.reader ??= new Html5Qrcode('qr-reader', {
        formatsToSupport: [Html5QrcodeSupportedFormats.QR_CODE],
        verbose: false,
      });
      const result = await this.reader.scanFile(file, false);
      if (this.alive) this.decoded.emit(result);
    } catch {
      this.message.set('QR no legible. Usa otra imagen.');
    } finally {
      if (this.alive) {
        this.busy.set(false);
        inputEl.value = '';
      }
    }
  }

  ngOnDestroy() {
    this.alive = false;
    if (this.reader?.isScanning) void this.reader.stop().catch(() => {});
  }
}
