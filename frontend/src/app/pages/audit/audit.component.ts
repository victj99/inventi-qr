import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { DatePipe } from '@angular/common';
import { StoreService } from '../../core/services/store.service';
import { IconComponent } from '../../components/icon/icon.component';
import { ScannerComponent, ScannerFeedback } from '../../components/scanner/scanner.component';
import { ModalComponent } from '../../components/modal/modal.component';
import { humano, nombreActivo, tipoIcon } from '../../core/models/util';
import { api, descargarReporte } from '../../core/services/api.service';
import { Area } from '../../core/models/tipos';

@Component({
  selector: 'app-audit',
  standalone: true,
  imports: [
    FormsModule,
    RouterLink,
    DatePipe,
    IconComponent,
    ScannerComponent,
    ModalComponent,
  ],
  templateUrl: './audit.component.html',
  styleUrls: ['./audit.component.css'],
})
export class AuditComponent implements OnInit {
  s = inject(StoreService);
  nombre = nombreActivo;
  icon = tipoIcon;
  humano = humano;
  scanner = signal(false);
  scannerFeedback = signal<ScannerFeedback | null>(null);
  confirmandoDescarte = signal(false);
  areasActivas = signal<string[]>([]);
  code = '';
  reviewed = false;
  ubicacion = signal('');
  ubicaciones = computed(() => [
    ...new Set([
      ...this.areasActivas(),
      ...this.s
        .activos()
        .filter((a) => a.estadoOp !== 'de baja')
        .map((a) => a.ubicacion),
    ]),
  ]);

  ngOnInit() {
    void api
      .get<Area[]>('/areas')
      .then((list) => this.areasActivas.set(list.filter((a) => a.activa).map((a) => a.nombre)))
      .catch(() => {});
  }
  esperadosPreview = computed(() =>
    this.s
      .activos()
      .filter((a) => a.ubicacion === this.ubicacion() && a.estadoOp !== 'de baja'),
  );
  esperados = computed(() => {
    const aud = this.s.auditoria();
    return aud ? this.s.activos().filter((a) => aud.esperados.includes(a.id)) : [];
  });
  lectura(id: string) {
    return (this.s.auditoria()?.lecturas ?? []).find((r) => r.activoId === id);
  }
  pendientes = computed(() => this.esperados().filter((a) => !this.lectura(a.id)));

  async iniciar() {
    try {
      await this.s.iniciarAuditoria(this.ubicacion());
    } catch (e) {
      this.s.notify((e as Error).message, 'error');
    }
  }
  async manual() {
    await this.s.scan(this.code);
    this.code = '';
  }
  abrirScanner() {
    this.scannerFeedback.set(null);
    this.scanner.set(true);
  }
  async scanned(value: string) {
    const r = await this.s.scan(value, 'Cámara');
    if (r.status === 'ok') {
      this.scannerFeedback.set({ text: `${r.codigo} verificado`, tone: 'ok' });
    } else if (r.status === 'other') {
      this.scannerFeedback.set({ text: `${r.codigo} pertenece a otra ubicación`, tone: 'warn' });
    } else if (r.status === 'duplicate') {
      this.scannerFeedback.set({ text: `${r.codigo} ya estaba leído`, tone: 'info' });
    } else if (r.status === 'unknown') {
      this.scannerFeedback.set({ text: 'QR no registrado en el inventario', tone: 'warn' });
    }
  }
  async pdf(id: string, ubicacion: string) {
    try {
      await descargarReporte(
        '/reportes/auditoria-' + id + '.pdf',
        'auditoria-' + ubicacion + '.pdf',
      );
    } catch (e) {
      this.s.notify((e as Error).message, 'error');
    }
  }
  async xlsx(id: string, ubicacion: string) {
    try {
      await descargarReporte(
        '/reportes/auditoria-' + id + '.xlsx',
        'discrepancias-' + ubicacion + '.xlsx',
      );
    } catch (e) {
      this.s.notify((e as Error).message, 'error');
    }
  }
  async confirmarDescarte() {
    this.confirmandoDescarte.set(false);
    await this.s.reiniciarAuditoria();
  }
}
