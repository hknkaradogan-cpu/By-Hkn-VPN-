# By-Hkn VPN

Tamamen ücretsiz, reklamsız, kişisel kullanım için Android VPN uygulaması.

- **Bağlan / Bağlantıyı kes** – tek büyük düğme
- **Ülke seç** – onlarca ülke, ya da "En hızlı (otomatik)"
- Bir sunucu yanıt vermezse aynı ülkedeki sıradaki sunucuyu otomatik dener
- Reklam yok, hesap yok, takip yok

## APK indir

Sağdaki **Releases** bölümünden en son `By-Hkn-VPN.apk` dosyasını indirip telefonuna kur
(ilk kurulumda "bilinmeyen kaynaklara izin ver" demen gerekir).

Her `main` dalına gönderimde GitHub Actions APK'yı otomatik derler ve yeni bir Release yayınlar.

## Nasıl çalışır

- Sunucular: [VPN Gate](https://www.vpngate.net) – Tsukuba Üniversitesi'nin ücretsiz, gönüllü
  sunucu ağı. Liste uygulama içinden çekilir.
- VPN motoru: [OpenVPN for Android (ics-openvpn)](https://github.com/schwabe/ics-openvpn), GPLv2.
  Bu depo motoru `ENGINE_COMMIT` sürümünde indirir ve `overlay/` klasöründeki By-Hkn arayüzünü üzerine koyar.

## Notlar

- Gönüllü sunucular olduğu için hız ve süreklilik garanti değildir; bağlanmazsa başka ülke seç.
- VPN Gate sunucu işletmecileri bağlantı kayıtlarını tutabilir. Hassas işler için bunu göz önünde bulundur.
- `byhkn.keystore` imza anahtarıdır; güncellemelerin eski sürümün üzerine kurulabilmesi için depoda tutulur.

## Lisans

GPLv2 (OpenVPN for Android motoru nedeniyle).
