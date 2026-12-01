/* The bridge between the JavaFX screens and the Leaflet survey sheet. Java calls window.sadak.*;
   clicks on the map call back into Java through window.javaApp (set by MapView). */
(function () {
  'use strict';
  const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const time = ms => ms ? new Date(ms).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit', timeZone: 'Asia/Kolkata' }) : '—';

  let sheet = null, map = null;
  const state = {
    trips: new Map(), markers: new Map(), routeLines: new Map(), vehicles: new Map(), selected: null,
    detailLayer: null, routesLayer: null, extraLayer: null
  };

  function init(opts) {
    sheet = SheetMap.create(document.getElementById('sheet'), opts || {});
    map = sheet.map;
    state.routesLayer = L.layerGroup().addTo(map);
    state.detailLayer = L.layerGroup().addTo(map);
    state.extraLayer = L.layerGroup().addTo(map);
  }

  function call(name, arg) {
    if (window.javaApp) { try { window.javaApp[name](arg); } catch (e) { /* the screen went away */ } }
  }

  function warehouses(list) {
    list.forEach(w => {
      L.marker([w.lat, w.lng], { icon: SheetMap.warehouseIcon(w.code), keyboard: false, zIndexOffset: -100 })
        .bindTooltip(`<strong>${esc(w.name)}</strong><br>${esc(w.city)} · square ${esc(w.grid)}`, { className: 'sym-tip', direction: 'top', offset: [0, -6] })
        .addTo(map);
    });
  }

  function fleet(list) {
    list.forEach(v => state.vehicles.set(v.id, v));
  }

  function trips(list) {
    const ids = new Set();
    list.forEach(t => { state.trips.set(t.tripId, t); ids.add(t.tripId); });
    for (const id of [...state.trips.keys()]) {
      if (!ids.has(id)) {
        state.trips.delete(id);
        const line = state.routeLines.get(id);
        if (line) { state.routesLayer.removeLayer(line); state.routeLines.delete(id); }
      }
    }
    restyle();
  }

  function routes(list) {
    list.forEach(r => {
      if (state.routeLines.has(r.tripId)) return;
      const line = L.polyline(SheetMap.decode(r.geometry), {
        pane: 'routes', color: '#1b5c9e', weight: 2, opacity: 0.4, dashArray: '6 6', interactive: false
      }).addTo(state.routesLayer);
      state.routeLines.set(r.tripId, line);
    });
    restyle();
  }

  function positions(list) {
    const seen = new Set();
    list.forEach(p => {
      seen.add(p.v);
      let m = state.markers.get(p.v);
      if (m && m._idle) { map.removeLayer(m); m = null; }
      if (!m) {
        m = L.marker([p.lat, p.lng], { keyboard: false, riseOnHover: true, icon: SheetMap.vehicleIcon('', 'LOW', 0, '') }).addTo(map);
        const marker = m;
        marker.on('click', () => { if (marker._tripId) call('select', marker._tripId); });
        state.markers.set(p.v, m);
      } else {
        SheetMap.glide(m, [p.lat, p.lng], 950);
      }
      m._tripId = p.trip || null;
      m._pos = p;
      setIcon(m, p.trip ? state.trips.get(p.trip) : null, p);
    });
    state.vehicles.forEach((v, id) => {
      if (state.markers.has(id) || v.status === 'ON_TRIP') return;
      const m = L.marker([v.lat, v.lng], { keyboard: false, icon: SheetMap.idleIcon(v.registration.slice(-4)) })
        .bindTooltip(`${esc(v.registration)} · ${esc(v.statusLabel)}`, { className: 'sym-tip', direction: 'top' }).addTo(map);
      m._idle = true;
      state.markers.set(id, m);
    });
    for (const [id, m] of [...state.markers.entries()]) {
      if (!m._idle && !seen.has(id)) { map.removeLayer(m); state.markers.delete(id); }
    }
  }

  function dimmed(trip) {
    return state.selected !== null && (!trip || trip.tripId !== state.selected);
  }

  function setIcon(m, trip, p) {
    if (m._idle) return;
    const band = trip ? trip.riskBand : 'LOW';
    const label = trip ? trip.code : (state.vehicles.get(m._pos && m._pos.v) || {}).registration || '';
    const stale = p && p.stale;
    const selected = state.selected !== null && trip && state.selected === trip.tripId;
    const heading = (p && p.h) || 0;
    // The icon is rebuilt only when its look changes; a turn just rotates the arrow already on the map,
    // so markers do not blink every second.
    const key = [band, label, stale, selected, dimmed(trip)].join('|');
    if (m._key === key) {
      const el = m.getElement();
      const arrow = el && el.querySelector('.sym-arrow');
      if (arrow && m._heading !== Math.round(heading)) {
        arrow.style.transform = 'rotate(' + heading + 'deg)';
        m._heading = Math.round(heading);
      }
      return;
    }
    m._key = key;
    m._heading = Math.round(heading);
    const states = [stale ? 'stale' : '', selected ? 'selected' : '', dimmed(trip) ? 'dim' : ''].filter(Boolean).join(' is-');
    m.setIcon(SheetMap.vehicleIcon(label, band, (p && p.h) || 0, states));
    m.setZIndexOffset(selected ? 1000 : (band === 'HIGH' ? 300 : 0));
    if (trip) {
      m.bindTooltip(`<strong>${esc(trip.code)}</strong> · ${esc(trip.registration)}<br>${esc(trip.driver)}<br>${esc(trip.condition)} · square ${esc(trip.grid)}`,
        { className: 'sym-tip', direction: 'top', offset: [0, -10] });
    }
  }

  function restyle() {
    state.markers.forEach(m => {
      if (m._idle) {
        const el = m.getElement();
        if (el) el.classList.toggle('is-dim', state.selected !== null);
        return;
      }
      setIcon(m, m._tripId ? state.trips.get(m._tripId) : null, m._pos);
    });
    state.routeLines.forEach((line, tripId) => {
      line.setStyle({ opacity: state.selected === null ? 0.4 : (tripId === state.selected ? 0 : 0.12) });
    });
  }

  function select(tripId) {
    state.selected = tripId;
    if (tripId === null) state.detailLayer.clearLayers();
    restyle();
  }

  /** A trip's routes (old ones grey), the road travelled, numbered stops and its warehouse. */
  function detail(d) {
    const layer = state.detailLayer;
    layer.clearLayers();
    const bounds = [];
    (d.routes || []).forEach(r => {
      const pts = SheetMap.decode(r.geometry);
      L.polyline(pts, {
        pane: 'routes', color: r.active ? '#1b5c9e' : '#7d7a69', weight: r.active ? 4 : 2,
        opacity: r.active ? 0.9 : 0.6, dashArray: r.active ? '10 7' : '4 6', interactive: false
      }).addTo(layer);
      if (r.active) pts.forEach(p => bounds.push(p));
    });
    if (d.trail && d.trail.length > 1) {
      L.polyline(d.trail, { pane: 'routes', color: '#1e1b16', weight: 4, opacity: 0.9, interactive: false }).addTo(layer);
      d.trail.forEach(p => bounds.push(p));
    }
    (d.stops || []).forEach(s => {
      L.marker([s.lat, s.lng], { icon: SheetMap.stopIcon(s.seq, s.status, s.next, s.kind), keyboard: false })
        .bindTooltip(`<strong>${s.seq}. ${esc(s.name)}</strong><br>ETA ${time(s.eta)}${s.deadline ? ' · due ' + time(s.deadline) : ''}`, { className: 'sym-tip', direction: 'top' })
        .addTo(layer);
      bounds.push([s.lat, s.lng]);
    });
    if (d.warehouse) {
      L.marker([d.warehouse.lat, d.warehouse.lng], { icon: SheetMap.warehouseIcon(d.warehouse.code), keyboard: false }).addTo(layer);
      bounds.push([d.warehouse.lat, d.warehouse.lng]);
    }
    if (d.truck) {
      L.marker([d.truck.lat, d.truck.lng], { icon: SheetMap.vehicleIcon(d.truck.label || '', d.truck.band || 'LOW', d.truck.h || 0, 'selected'), keyboard: false, zIndexOffset: 1000 }).addTo(layer);
      bounds.push([d.truck.lat, d.truck.lng]);
    }
    if (d.you) {
      L.marker([d.you.lat, d.you.lng], { icon: L.divIcon({ className: '', html: '<div class="you"></div>', iconSize: [14, 14], iconAnchor: [7, 7] }) })
        .bindTooltip(d.you.label || 'You', { permanent: true, direction: 'right', className: 'sym-tip' }).addTo(layer);
      bounds.push([d.you.lat, d.you.lng]);
    }
    if (d.fit !== false && bounds.length) {
      // after the sheet's first resize, which fits all of Punjab once
      setTimeout(() => {
        if (d.instant) map.fitBounds(bounds, { padding: [30, 30], maxZoom: 12 });
        else map.flyToBounds(bounds, { padding: [40, 40], duration: 0.8, maxZoom: 12 });
      }, d.instant ? 450 : 0);
    }
  }

  /** Planning: candidate parcels (small dots) and the chosen ones (numbered). */
  function points(p) {
    const layer = state.extraLayer;
    layer.clearLayers();
    const bounds = [];
    if (p.warehouse) {
      L.marker([p.warehouse.lat, p.warehouse.lng], { icon: SheetMap.warehouseIcon(p.warehouse.code), keyboard: false }).addTo(layer);
      bounds.push([p.warehouse.lat, p.warehouse.lng]);
    }
    (p.items || []).forEach(s => {
      const icon = s.seq ? SheetMap.stopIcon(s.seq, 'PENDING', true, 'DELIVERY')
        : SheetMap.idleIcon('');
      L.marker([s.lat, s.lng], { icon, keyboard: false }).bindTooltip(esc(s.name), { className: 'sym-tip', direction: 'top' }).addTo(layer);
      bounds.push([s.lat, s.lng]);
    });
    if (p.fit && bounds.length > 1) setTimeout(() => map.fitBounds(bounds, { padding: [30, 30], maxZoom: 11 }), 450);
  }

  function clearExtra() {
    state.extraLayer.clearLayers();
  }

  function invalidate() {
    if (map) map.invalidateSize({ pan: false });
  }

  /** Booking a parcel: a click on the map sets the drop point. */
  let pickMarker = null;
  function pick() {
    map.getContainer().style.cursor = 'crosshair';
    map.on('click', e => {
      if (pickMarker) map.removeLayer(pickMarker);
      pickMarker = L.marker(e.latlng, { icon: SheetMap.stopIcon('', 'PENDING', true, 'DELIVERY'), keyboard: false }).addTo(map);
      if (window.javaApp) window.javaApp.picked(e.latlng.lat, e.latlng.lng);
    });
  }

  function setPick(p) {
    if (pickMarker) map.removeLayer(pickMarker);
    pickMarker = L.marker([p.lat, p.lng], { icon: SheetMap.stopIcon('', 'PENDING', true, 'DELIVERY'), keyboard: false }).addTo(map);
  }

  /** The customer's tracking map: roughly where the truck is, the road to the address, and "You". */
  function track(t) {
    const layer = state.detailLayer;
    layer.clearLayers();
    const bounds = [];
    if (t.todo) {
      const pts = SheetMap.decode(t.todo);
      L.polyline(pts, { pane: 'routes', color: '#1b5c9e', weight: 3, opacity: 0.9, dashArray: '8 6', interactive: false }).addTo(layer);
      pts.forEach(p => bounds.push(p));
    }
    if (t.area) {
      L.circle([t.area.lat, t.area.lng], { radius: 1100, color: '#1b5c9e', weight: 2, fillColor: '#1b5c9e', fillOpacity: 0.15, interactive: false }).addTo(layer);
      if (t.area.label) {
        L.marker([t.area.lat, t.area.lng], { opacity: 0, keyboard: false })
          .bindTooltip(esc(t.area.label), { permanent: true, direction: 'top', className: 'trk-left' }).addTo(layer);
      }
      bounds.push([t.area.lat, t.area.lng]);
    }
    if (t.you) {
      L.marker([t.you.lat, t.you.lng], { icon: L.divIcon({ className: '', html: '<div style="color:#1b5c9e;font:700 18px var(--font);text-shadow:0 0 3px #fff">★</div>', iconSize: [18, 18], iconAnchor: [9, 9] }) })
        .bindTooltip('You', { permanent: true, direction: 'right', className: 'sym-tip' }).addTo(layer);
      bounds.push([t.you.lat, t.you.lng]);
    }
    setTimeout(() => {
      if (bounds.length > 1) map.fitBounds(bounds, { padding: [30, 30], maxZoom: 12 });
      else if (bounds.length === 1) map.setView(bounds[0], 11);
    }, 450);
  }

  window.sadak = { init, warehouses, fleet, trips, routes, positions, select, detail, points, clearExtra, invalidate, pick, setPick, track };
})();
