import { Component, computed, effect, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { StoreService } from '../../core/services/store.service';
import { api } from '../../core/services/api.service';
import { IconComponent } from '../../components/icon/icon.component';
import { ModalComponent } from '../../components/modal/modal.component';
import { humano, nombreActivo, tipoIcon } from '../../core/models/util';
import { can } from '../../core/models/permisos';
import { qrDataUrl } from '../../core/models/qr';
import { PRIORIDAD_MAX, prioridadRenovacion } from '../../core/models/domain';

const hoy = () => new Date().toISOString().slice(0, 10);

@Component({
  selector: 'app-asset-detail',
  standalone: true,
  imports: [RouterLink, DatePipe, IconComponent, ModalComponent, FormsModule],
  templateUrl: './asset-detail.component.html',
  styleUrls: ['./asset-detail.component.css'],
})
export class AssetDetailComponent {
  s = inject(StoreService);
  router = inject(Router);
  nombre = nombreActivo;
  icon = tipoIcon;
  humano = humano;
  prioridadMax = PRIORIDAD_MAX;
  private params = toSignal(inject(ActivatedRoute).paramMap);
  asset = computed(() => this.s.asset(this.params()?.get('id') || ''));
  qr = signal('');
  asignando = signal(false);
  registroForm = signal(false);
  evidenciaPreview = signal<string | null>(null);
  evidenciaAbierta = signal<{ titulo: string; imagen: string } | null>(null);
  iaBusy = signal(false);
  diagnostico = signal<{
    categoria: string;
    urgencia: string;
    resumen: string;
    pasosPrevios: string[];
    origen: string;
  } | null>(null);
  responsable = '';
  nuevo: { tipo: 'falla' | 'mantenimiento'; descripcion: string; tecnico: string; costo: string; proxima: string } = {
    tipo: 'falla', descripcion: '', tecnico: '', costo: '', proxima: '',
  };
  registros = computed(() => {
    const a = this.asset();
    return a ? this.s.registrosDe(a.id) : [];
  });
  historial = computed(() => {
    const a = this.asset();
    return a ? this.s.historial().filter((h) => h.activoId === a.id) : [];
  });
  prioridad = computed(() => {
    const a = this.asset();
    return a ? prioridadRenovacion(a, this.s.registros(), hoy()) : { score: 0, nivel: 'baja' as const, factores: [] };
  });
  puede(accion: string) { return can(this.s.usuario()?.rol, accion); }

  constructor() {
    effect(() => {
      const a = this.asset();
      if (a) void qrDataUrl(a).then((url) => this.qr.set(url));
    });
  }

  private async run(fn: () => Promise<unknown>) {
    try { await fn(); } catch (e) { this.s.notify((e as Error).message, 'error'); }
  }
  asignar() {
    const a = this.asset();
    if (!a) return;
    void this.run(async () => { await this.s.asignar(a.id, this.responsable.trim()); this.asignando.set(false); this.responsable = ''; });
  }
  devolver() {
    const a = this.asset();
    if (a) void this.run(() => this.s.devolver(a.id));
  }
  baja() {
    const a = this.asset();
    if (a && confirm('¿Dar de baja ' + a.codigo + '? El historial se conserva.')) {
      void this.run(() => this.s.darDeBaja(a.id));
    }
  }
  registrar() {
    const a = this.asset();
    if (!a) return;
    void this.run(async () => {
      await this.s.registrar({
        activoId: a.id,
        tipo: this.nuevo.tipo,
        descripcion: this.nuevo.descripcion.trim(),
        tecnico: this.nuevo.tecnico,
        costo: this.nuevo.costo || null,
        proxima: this.nuevo.proxima || null,
        evidenciaImagen: this.evidenciaPreview(),
      });
      this.registroForm.set(false);
      this.evidenciaPreview.set(null);
      this.diagnostico.set(null);
      this.nuevo = { tipo: 'falla', descripcion: '', tecnico: '', costo: '', proxima: '' };
    });
  }
  async analizarFalla() {
    const a = this.asset();
    if (!a || !this.nuevo.descripcion.trim()) return;
    this.iaBusy.set(true);
    try {
      const res = await api.post<{
        categoria: string;
        urgencia: string;
        resumen: string;
        pasosPrevios: string[];
        origen: string;
      }>('/ia/diagnosticar-falla', {
        activoId: a.id,
        descripcion: this.nuevo.descripcion.trim(),
      });
      this.diagnostico.set(res);
    } catch (e) {
      this.s.notify((e as Error).message, 'error');
    } finally {
      this.iaBusy.set(false);
    }
  }
  async seleccionarEvidencia(event: Event) {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) return;
    if (!file.type.startsWith('image/')) {
      this.s.notify('Selecciona un archivo de imagen.', 'error');
      return;
    }
    try {
      const dataUrl = await this.comprimirImagen(file);
      this.evidenciaPreview.set(dataUrl);
    } catch {
      this.s.notify('No se pudo procesar la fotografía.', 'error');
    }
  }
  private comprimirImagen(file: File): Promise<string> {
    return new Promise((resolve, reject) => {
      const img = new Image();
      const objUrl = URL.createObjectURL(file);
      img.onload = () => {
        URL.revokeObjectURL(objUrl);
        const maxSide = 1024;
        const scale = Math.min(1, maxSide / Math.max(img.width, img.height));
        const w = Math.max(1, Math.round(img.width * scale));
        const h = Math.max(1, Math.round(img.height * scale));
        const canvas = document.createElement('canvas');
        canvas.width = w;
        canvas.height = h;
        const ctx = canvas.getContext('2d');
        if (!ctx) {
          reject(new Error('Canvas no disponible'));
          return;
        }
        ctx.drawImage(img, 0, 0, w, h);
        resolve(canvas.toDataURL('image/jpeg', 0.72));
      };
      img.onerror = () => {
        URL.revokeObjectURL(objUrl);
        reject(new Error('Imagen inválida'));
      };
      img.src = objUrl;
    });
  }
  async verEvidencia(id: string, titulo: string) {
    try {
      const res = await api.get<{ id: string; evidenciaImagen: string }>(`/registros/${id}/evidencia`);
      if (!res.evidenciaImagen) {
        this.s.notify('Este registro no tiene fotografía adjunta.', 'info');
        return;
      }
      this.evidenciaAbierta.set({ titulo, imagen: res.evidenciaImagen });
    } catch (e) {
      this.s.notify((e as Error).message, 'error');
    }
  }
  cerrar(id: string) {
    void this.run(() => this.s.cerrarRegistro(id));
  }
}
