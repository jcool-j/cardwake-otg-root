(function () {
  var B = window.CardwakeAndroid;
  if (!B || typeof B.usbOpen !== 'function' || window.__cwUsbShim) return;
  window.__cwUsbShim = true;
  var he = (document.documentElement.lang || 'he') === 'he';
  function toB64(u8) {
    var s = '', step = 32768;
    for (var i = 0; i < u8.length; i += step) s += String.fromCharCode.apply(null, u8.subarray(i, i + step));
    return btoa(s);
  }
  function fromB64(b) {
    var s = atob(b), u = new Uint8Array(s.length);
    for (var i = 0; i < s.length; i++) u[i] = s.charCodeAt(i);
    return u;
  }
  function waitPermission(name) {
    return new Promise(function (resolve) {
      var done = false;
      function h(ev) { if (done) return; done = true; window.removeEventListener('cardwake-otg-perm', h); resolve(ev.detail === true); }
      window.addEventListener('cardwake-otg-perm', h);
      setTimeout(function () { if (!done) { done = true; window.removeEventListener('cardwake-otg-perm', h); resolve(false); } }, 120000);
      B.requestOtgPermission(name);
    });
  }
  function makeDevice(info) {
    return {
      vendorId: info.vendorId, productId: info.productId,
      productName: info.product || 'USB OTG Storage', manufacturerName: info.manufacturer || '', serialNumber: info.serial || '',
      configuration: { interfaces: [{ interfaceNumber: info.interfaceNumber, alternates: [{
        interfaceClass: 8, interfaceSubclass: 6, interfaceProtocol: 80,
        endpoints: [
          { type: 'bulk', direction: 'in', endpointNumber: info.epIn },
          { type: 'bulk', direction: 'out', endpointNumber: info.epOut }
        ] }] }] },
      open: async function () {}, selectConfiguration: async function () {}, claimInterface: async function () {},
      releaseInterface: async function () {}, close: async function () { B.usbClose(); },
      transferOut: async function (ep, data) {
        var u8 = ArrayBuffer.isView(data) ? new Uint8Array(data.buffer, data.byteOffset, data.byteLength) : new Uint8Array(data);
        var r = JSON.parse(B.usbBulkOut(toB64(u8)));
        if (!r.ok) throw new Error(r.error || 'USB write failed');
        return { status: 'ok', bytesWritten: u8.length };
      },
      transferIn: async function (ep, len) {
        var r = JSON.parse(B.usbBulkIn(len));
        if (!r.ok) throw new Error(r.error || 'USB read failed');
        var u8 = fromB64(r.data);
        return { status: 'ok', data: new DataView(u8.buffer, 0, u8.length) };
      }
    };
  }
  var shim = {
    getDevices: async function () { return []; },
    requestDevice: async function () {
      var list = JSON.parse(B.usbListStorage());
      if (!list.length) throw new Error(he
        ? 'לא זוהה התקן אחסון OTG. חבר קורא כרטיסים/כונן לכבל OTG ונסה שוב.'
        : 'No USB storage device detected over OTG. Plug in the reader/drive and try again.');
      var d = list[0];
      if (!d.hasPermission) {
        var ok = await waitPermission(d.deviceName);
        if (!ok) throw new Error(he ? 'הרשאת USB נדחתה' : 'USB permission denied');
      }
      var info = JSON.parse(B.usbOpen(d.deviceName));
      if (!info.ok) throw new Error(info.error || 'USB open failed');
      return makeDevice(info);
    }
  };
  try { Object.defineProperty(navigator, 'usb', { value: shim, configurable: true }); } catch (e) {}
})();
