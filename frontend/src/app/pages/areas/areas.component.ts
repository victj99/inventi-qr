import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { api } from '../../core/services/api.service';
import { StoreService } from '../../core/services/store.service';
import { IconComponent } from '../../components/icon/icon.component';
import { ModalComponent } from '../../components/modal/modal.component';
import { Area } from '../../core/models/tipos';

@Component({
  selector: 'app-areas',
  standalone: true,
  imports: [FormsModule, IconComponent, ModalComponent],
  templateUrl: './areas.component.html',
  styleUrl: './areas.component.css',
})
export class AreasComponent implements OnInit {
  s = inject(StoreService);
  areas = signal<Area[]>([]);
  cargando = signal(false);
  q = signal('');

  formAbierto = signal(false);
  nuevo = { nombre: '', descripcion: '', responsableSugerido: '' };

  editando = signal<Area | null>(null);
  editModel = { nombre: '', descripcion: '', responsableSugerido: '', activa: true };
  editError = signal('');

  readonly resumen = computed(() => {
    const lista = this.areas();
    return {
      total: lista.length,
      activas: lista.filter((a) => a.activa).length,
      activosTotales: lista.reduce((acc, a) => acc + (a.activos ?? 0), 0),
    };
  });

  readonly filtradas = computed(() => {
    const q = this.q().trim().toLocaleLowerCase();
    return this.areas().filter(
      (a) =>
        !q ||
        a.nombre.toLocaleLowerCase().includes(q) ||
        (a.responsableSugerido || '').toLocaleLowerCase().includes(q) ||
        (a.descripcion || '').toLocaleLowerCase().includes(q),
    );
  });

  ngOnInit() {
    void this.cargar();
  }

  async cargar() {
    this.cargando.set(true);
    try {
      this.areas.set(await api.get<Area[]>('/areas'));
    } catch (e) {
      this.s.notify((e as Error).message, 'error');
    } finally {
      this.cargando.set(false);
    }
  }

  abrirForm() {
    this.nuevo = { nombre: '', descripcion: '', responsableSugerido: '' };
    this.formAbierto.set(true);
  }

  async crear() {
    try {
      await api.post<Area>('/areas', this.nuevo);
      this.formAbierto.set(false);
      await this.cargar();
      this.s.notify('Área registrada.');
    } catch (e) {
      this.s.notify((e as Error).message, 'error');
    }
  }

  abrirEdicion(a: Area) {
    this.editModel = {
      nombre: a.nombre,
      descripcion: a.descripcion ?? '',
      responsableSugerido: a.responsableSugerido ?? '',
      activa: a.activa,
    };
    this.editError.set('');
    this.editando.set(a);
  }

  async guardarEdicion() {
    const a = this.editando();
    if (!a) return;
    this.editError.set('');
    try {
      await api.patch<Area>(`/areas/${a.id}`, this.editModel);
      this.editando.set(null);
      await Promise.all([this.cargar(), this.s.refrescar()]);
      this.s.notify('Área actualizada.');
    } catch (e) {
      this.editError.set((e as Error).message);
    }
  }

  async toggleActiva(a: Area) {
    try {
      await api.patch<Area>(`/areas/${a.id}`, { activa: !a.activa });
      await this.cargar();
      this.s.notify(a.activa ? 'Área desactivada.' : 'Área reactivada.');
    } catch (e) {
      this.s.notify((e as Error).message, 'error');
    }
  }
}
