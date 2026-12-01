import { computed, effect, inject, Injectable, signal } from '@angular/core';
import { SwPush } from '@angular/service-worker';
import { api } from './api.service';
import { StoreService } from './store.service';
import { Notificacion } from '../models/tipos';

@Injectable({ providedIn: 'root' })
export class PushService {
  private swPush = inject(SwPush);
  private store = inject(StoreService);

  readonly soportado =
    typeof window !== 'undefined' &&
    'Notification' in window &&
    'PushManager' in window &&
    this.swPush.isEnabled;

  readonly permiso = signal<NotificationPermission>(
    typeof window !== 'undefined' && 'Notification' in window
      ? Notification.permission
      : 'default',
  );
  readonly suscrito = signal(false);
  readonly busy = signal(false);
  readonly items = signal<Notificacion[]>([]);
  readonly noLeidas = signal(0);
  readonly habilitadoServidor = signal(true);
  readonly estadoLabel = computed(() => {
    if (!this.swPush.isEnabled) return 'Push del SO disponible en build de producción (HTTPS)';
    if (!this.soportado) return 'Este navegador no soporta notificaciones push';
    if (this.permiso() === 'denied') return 'Permiso bloqueado en el navegador';
    if (this.suscrito()) return 'Notificaciones push activas en este dispositivo';
    return 'Notificaciones push desactivadas';
  });

  private pollTimer?: ReturnType<typeof setInterval>;

  constructor() {
    effect(() => {
      const u = this.store.usuario();
      if (u) {
        void this.refrescarBandeja();
        void this.sincronizarEstadoSuscripcion();
        this.iniciarPolling();
      } else {
        this.detenerPolling();
        this.items.set([]);
        this.noLeidas.set(0);
        this.suscrito.set(false);
      }
    });

    if (this.swPush.isEnabled) {
      this.swPush.messages.subscribe(() => {
        void this.refrescarBandeja();
      });
    }
  }

  private iniciarPolling() {
    this.detenerPolling();
    this.pollTimer = setInterval(() => {
      if (this.store.online() && this.store.usuario() && document.visibilityState === 'visible') {
        void this.refrescarBandeja();
      }
    }, 60000);
  }

  private detenerPolling() {
    if (this.pollTimer) {
      clearInterval(this.pollTimer);
      this.pollTimer = undefined;
    }
  }

  private async sincronizarEstadoSuscripcion() {
    if (!this.swPush.isEnabled) return;
    try {
      const reg = await navigator.serviceWorker.ready;
      const sub = await reg.pushManager.getSubscription();
      this.suscrito.set(!!sub);
      if ('Notification' in window) this.permiso.set(Notification.permission);
    } catch {
      this.suscrito.set(false);
    }
  }

  async refrescarBandeja() {
    if (!this.store.usuario() || this.store.offline()) return;
    try {
      const res = await api.get<{ items: Notificacion[]; noLeidas: number }>('/notificaciones');
      this.items.set(res.items ?? []);
      this.noLeidas.set(res.noLeidas ?? 0);
    } catch {
      /* bandeja silenciosa si hay corte temporal */
    }
  }

  async activarPush() {
    if (!this.soportado) {
      this.store.notify(
        'Las notificaciones push del sistema requieren la app instalada o en producción (HTTPS).',
        'info',
      );
      return;
    }
    this.busy.set(true);
    try {
      const { publicKey, habilitado } = await api.get<{
        publicKey: string;
        habilitado: boolean;
      }>('/push/clave-publica');
      this.habilitadoServidor.set(habilitado);
      if (!habilitado || !publicKey) {
        this.store.notify('El servidor no tiene VAPID habilitado.', 'error');
        return;
      }
      const sub = await this.swPush.requestSubscription({ serverPublicKey: publicKey });
      const raw = sub.toJSON();
      await api.post('/push/suscripciones', {
        endpoint: raw.endpoint,
        keys: raw.keys,
      });
      this.permiso.set(Notification.permission);
      this.suscrito.set(true);
      this.store.notify('Notificaciones push activadas en este dispositivo.', 'success');
    } catch (e) {
      if ('Notification' in window) this.permiso.set(Notification.permission);
      const msg =
        Notification.permission === 'denied'
          ? 'Permiso denegado. Habilita las notificaciones en la configuración del navegador.'
          : (e as Error).message || 'No se pudo activar las notificaciones push.';
      this.store.notify(msg, 'error');
    } finally {
      this.busy.set(false);
    }
  }

  async desactivarPush() {
    this.busy.set(true);
    try {
      const reg = await navigator.serviceWorker.ready;
      const sub = await reg.pushManager.getSubscription();
      if (sub) {
        const endpoint = sub.endpoint;
        await sub.unsubscribe();
        await api.del('/push/suscripciones?endpoint=' + encodeURIComponent(endpoint));
      }
      this.suscrito.set(false);
      this.store.notify('Notificaciones push desactivadas en este dispositivo.', 'info');
    } catch (e) {
      this.store.notify((e as Error).message || 'No se pudo desactivar.', 'error');
    } finally {
      this.busy.set(false);
    }
  }

  async enviarPrueba() {
    this.busy.set(true);
    try {
      const res = await api.post<{ ok: boolean; enviados: number }>('/push/prueba');
      await this.refrescarBandeja();
      if (res.enviados > 0) {
        this.store.notify('Notificación push enviada al dispositivo.', 'success');
      } else {
        this.store.notify(
          'Aviso guardado en tu bandeja. Activa Push en producción para verlo en el sistema operativo.',
          'info',
        );
      }
    } catch (e) {
      this.store.notify((e as Error).message, 'error');
    } finally {
      this.busy.set(false);
    }
  }

  async marcarLeida(n: Notificacion) {
    if (!n.leida) {
      try {
        await api.post(`/notificaciones/${n.id}/leer`);
        this.items.update((list) =>
          list.map((x) => (x.id === n.id ? { ...x, leida: true } : x)),
        );
        this.noLeidas.update((c) => Math.max(0, c - 1));
      } catch {
        /* silencioso */
      }
    }
  }

  async marcarTodasLeidas() {
    try {
      await api.post('/notificaciones/leer-todas');
      this.items.update((list) => list.map((x) => ({ ...x, leida: true })));
      this.noLeidas.set(0);
    } catch (e) {
      this.store.notify((e as Error).message, 'error');
    }
  }
}
