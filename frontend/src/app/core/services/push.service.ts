import { computed, effect, inject, Injectable, signal } from '@angular/core';
import { SwPush } from '@angular/service-worker';
import { api } from './api.service';
import { StoreService } from './store.service';
import { Notificacion } from '../models/tipos';

@Injectable({ providedIn: 'root' })
export class PushService {
  private swPush = inject(SwPush);
  private store = inject(StoreService);

  readonly notificacionesNavegador =
    typeof window !== 'undefined' && 'Notification' in window;
  readonly webPushDisponible =
    this.notificacionesNavegador && 'PushManager' in window && this.swPush.isEnabled;
  readonly soportado = this.notificacionesNavegador;

  readonly permiso = signal<NotificationPermission>(
    this.notificacionesNavegador ? Notification.permission : 'default',
  );
  readonly suscrito = signal(false);
  readonly busy = signal(false);
  readonly ultimoFeedback = signal('');
  readonly items = signal<Notificacion[]>([]);
  readonly noLeidas = signal(0);
  readonly habilitadoServidor = signal(true);
  readonly activoDispositivo = computed(() =>
    this.webPushDisponible ? this.suscrito() : this.permiso() === 'granted',
  );
  readonly estadoLabel = computed(() => {
    if (!this.notificacionesNavegador) return 'Este navegador no soporta notificaciones';
    if (this.permiso() === 'denied') return 'Permiso bloqueado en la configuración del navegador';
    if (this.webPushDisponible) {
      return this.suscrito()
        ? 'Notificaciones push activas en este dispositivo'
        : 'Pulsa «Activar avisos» para recibir notificaciones del sistema';
    }
    return this.permiso() === 'granted'
      ? 'Avisos locales del navegador activos (modo desarrollo)'
      : 'Pulsa «Activar avisos» para permitir notificaciones del sistema';
  });

  private pollTimer?: ReturnType<typeof setInterval>;
  private seenIds = new Set<string>();
  private inicializado = false;

  constructor() {
    effect(() => {
      const u = this.store.usuario();
      if (u) {
        this.inicializado = false;
        this.seenIds.clear();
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
    }, 30000);
  }

  private detenerPolling() {
    if (this.pollTimer) {
      clearInterval(this.pollTimer);
      this.pollTimer = undefined;
    }
  }

  private async sincronizarEstadoSuscripcion() {
    if (this.notificacionesNavegador) {
      this.permiso.set(Notification.permission);
    }
    if (!this.webPushDisponible) {
      this.suscrito.set(false);
      return;
    }
    try {
      const reg = await navigator.serviceWorker.ready;
      const sub = await reg.pushManager.getSubscription();
      if (!sub) {
        this.suscrito.set(false);
        return;
      }
      const { publicKey } = await api.get<{ publicKey: string; habilitado: boolean }>(
        '/push/clave-publica',
      );
      const currentKey = this.toBase64Url(sub.options?.applicationServerKey);
      if (publicKey && currentKey && currentKey !== publicKey) {
        // El servidor cambió de clave VAPID (ej. clave efímera tras reinicio): renovar suscripción.
        await sub.unsubscribe();
        this.suscrito.set(false);
        return;
      }
      this.suscrito.set(true);
    } catch {
      this.suscrito.set(false);
    }
  }

  private toBase64Url(buf: ArrayBuffer | null | undefined): string {
    if (!buf) return '';
    const bytes = new Uint8Array(buf);
    let bin = '';
    for (const b of bytes) bin += String.fromCharCode(b);
    return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }

  async refrescarBandeja() {
    if (!this.store.usuario() || this.store.offline()) return;
    try {
      const res = await api.get<{ items: Notificacion[]; noLeidas: number }>('/notificaciones');
      const lista = res.items ?? [];
      if (this.inicializado && !this.webPushDisponible && this.permiso() === 'granted') {
        for (const n of lista) {
          if (!n.leida && !this.seenIds.has(n.id)) {
            this.mostrarNotificacionLocal(n.titulo, n.cuerpo, n.url);
          }
        }
      }
      lista.forEach((n) => this.seenIds.add(n.id));
      this.inicializado = true;
      this.items.set(lista);
      this.noLeidas.set(res.noLeidas ?? 0);
    } catch {
      /* bandeja silenciosa si hay corte temporal */
    }
  }

  async activarPush() {
    if (!this.notificacionesNavegador) {
      this.store.notify('Este navegador no soporta notificaciones del sistema.', 'info');
      return;
    }
    this.busy.set(true);
    try {
      if (!this.webPushDisponible) {
        const perm = await Notification.requestPermission();
        this.permiso.set(perm);
        if (perm === 'granted') {
          this.store.notify(
            'Avisos del navegador activados (en desarrollo funciona con la pestaña abierta).',
            'success',
          );
        } else {
          this.store.notify(
            'Permiso denegado. Habilita las notificaciones para este sitio en tu navegador.',
            'error',
          );
        }
        return;
      }

      const { publicKey, habilitado } = await api.get<{
        publicKey: string;
        habilitado: boolean;
      }>('/push/clave-publica');
      this.habilitadoServidor.set(habilitado);
      if (!habilitado || !publicKey) {
        this.store.notify('El servidor no tiene VAPID habilitado.', 'error');
        return;
      }
      const reg = await navigator.serviceWorker.ready;
      const previa = await reg.pushManager.getSubscription();
      if (previa) {
        await previa.unsubscribe();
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
      if (this.notificacionesNavegador) this.permiso.set(Notification.permission);
      const msg =
        this.permiso() === 'denied'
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
      if (this.webPushDisponible) {
        const reg = await navigator.serviceWorker.ready;
        const sub = await reg.pushManager.getSubscription();
        if (sub) {
          const endpoint = sub.endpoint;
          await sub.unsubscribe();
          await api.del('/push/suscripciones?endpoint=' + encodeURIComponent(endpoint));
        }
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
    this.ultimoFeedback.set('');
    try {
      if (this.notificacionesNavegador && Notification.permission === 'default') {
        await this.activarPush();
      }
      const res = await api.post<{
        ok: boolean;
        enviados: number;
        suscripciones?: number;
        error?: string;
      }>('/push/prueba');
      await this.refrescarBandeja();
      if (res.enviados > 0) {
        const msg =
          'Push enviado (' + res.enviados + '). Si no aparece el banner, revisa «No molestar» o permisos del navegador en el sistema.';
        this.ultimoFeedback.set(msg);
        this.store.notify(msg, 'success');
      } else if (res.error) {
        this.suscrito.set(false);
        const msg = res.error + '. Pulsa «Activar avisos» nuevamente para renovar la suscripción.';
        this.ultimoFeedback.set(msg);
        this.store.notify(msg, 'error');
      } else if (this.notificacionesNavegador && Notification.permission === 'granted') {
        this.mostrarNotificacionLocal(
          'Notificaciones activas en InvenTI QR',
          'Recibirás avisos inmediatos cuando se reporten fallas o venzan garantías.',
          '/#/alertas',
        );
        const msg = 'Notificación enviada al navegador.';
        this.ultimoFeedback.set(msg);
        this.store.notify(msg, 'success');
      } else {
        const msg =
          'Aviso guardado en la bandeja. Pulsa «Activar avisos» para verlo en el sistema.';
        this.ultimoFeedback.set(msg);
        this.store.notify(msg, 'info');
      }
    } catch (e) {
      const msg = (e as Error).message;
      this.ultimoFeedback.set(msg);
      this.store.notify(msg, 'error');
    } finally {
      this.busy.set(false);
    }
  }

  private mostrarNotificacionLocal(titulo: string, cuerpo: string, url: string) {
    try {
      const n = new Notification(titulo, {
        body: cuerpo,
        icon: '/icons/icon-192x192.png',
      });
      n.onclick = () => {
        window.focus();
        if (url) location.hash = url.replace(/^\//, '');
        n.close();
      };
    } catch {
      /* algunos navegadores móviles exigen ServiceWorkerRegistration.showNotification */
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
