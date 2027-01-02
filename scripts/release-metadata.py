"""Read and describe the signed universal APK produced by the release job."""

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

MAX_RELEASE_NOTES = 4000


def field(pattern, text):
    match = re.search(pattern, text, re.MULTILINE)
    if not match:
        raise ValueError(f"Missing release information: {pattern}")
    return match[1]


def asset_name():
    version = os.environ["VERSION_NAME"]
    core = field(r"^([0-9]+\.[0-9]+\.[0-9]+)(?:[-+]|$)", version)
    return f"agro-v{core}.apk"


NOTE_MAP = (
    (re.compile(r"(^|/)fields/Sector(CreationDraft|Clipping|Editor|DistributionSection).*\.kt$"), "Sectores automáticos y recorte asistido"),
    (re.compile(r"(^|/)fields/SectorMapLivestock.*\.kt$"), "Ganadería en el mapa y selección del campo completo"),
    (re.compile(r"(^|/)(livestock/WholeField|WholeFieldLivestock|LivestockTransferDestinations).*\.kt$"), "Ganadería de campo completo y traslados sin delimitar sectores"),
    (re.compile(r"(^|/)livestock/operation/LivestockOperation.*\.kt$"), "Registro ganadero de campo completo"),
    (re.compile(r"(^|/)livestock/"), "Ganadería y operaciones de campo completo"),
    (re.compile(r"(^|/)rainfall/Rainfall(Form|Controls).*\.kt$"), "Registro de lluvias y registro simultáneo en varios establecimientos"),
    (re.compile(r"(^|/)rainfall/Rainfall(Screen|ViewModel|Chart).*\.kt$"), "Historial y gráficos de precipitaciones"),
    (re.compile(r"(^|/)(AgroDestination|AgroDrawer|RainfallNavigation)\.kt$"), "Nueva navegación mediante menú hamburguesa"),
    (re.compile(r"(^|/)(updates?|Update[A-Z][^/]*)(/|\.|$)"), "Actualizaciones dentro de Configuración"),
    (re.compile(r"(^|/)([^/]*Navigator|navigation)(\.|/|$)"), "Navegación más simple y confiable"),
    (re.compile(r"(^|/)(fields?|Field[A-Z][^/]*)(/|\.|$)"), "Gestión de campos y borradores"),
    (re.compile(r"(^|/)core/designsystem(/|$)"), "Interfaz Tinta y accesibilidad"),
    (re.compile(r"(^|/)(AgroApplication|MainActivity)\.kt$"), "Inicio y experiencia de uso"),
)
RELEASE_NOTES_BY_VERSION = {
    "1.1.0": (
        "Campo completo ganadero: registrá hacienda en todo el campo sin delimitar sectores, con confirmación explícita y sin superponer sectores existentes",
        "Superficie restante y geometrías automáticas editables que parten del perímetro del campo o de la superficie sin clasificar",
        "Recorte asistido: ajustá un sector dibujado a los límites del campo y de los sectores existentes, con vista previa y sin modificar vecinos",
        "Traslados hacia campos completamente ganaderos sin exigir una delimitación previa",
        "Acciones ganaderas en el mapa ampliado, con existencias, cabezas por hectárea, registro, historial y resumen",
        "Avisos contextuales actualizados: el campo exclusivamente ganadero ofrece registrar todo el campo en lugar de pedir sectores",
        "Ajuste consentido del sector de campo completo al modificar el perímetro del campo",
        "Todo funciona sin conexión y conserva los datos existentes",
    ),
    "1.0.0": (
        "Nueva sección Ganadería en el menú lateral, con consolidado global y acceso desde cada sector o campo",
        "Carga inicial e incorporaciones para las siete categorías bovinas, diferenciando incorporar animales de reemplazar existencias",
        "Traslados atómicos entre sectores del mismo campo o entre establecimientos ganaderos, con destinos elegibles",
        "Cambios de categoría y mortandad sin existencias negativas, con correcciones por recuento o compensaciones enlazadas sin borrar historial",
        "Archivado de sectores sin animales conservando su geometría e historial, con acceso discreto a Sectores archivados",
        "Indicador Cabezas/ha sobre superficie ganadera vigente y resúmenes por sector, campo y global con aviso de datos parciales",
        "Historial ganadero en tres niveles sin duplicar traslados y gráficos semanales, mensuales y anuales con pantalla completa también en lluvias",
        "Bienvenida mostrada una sola vez y aviso contextual por campo que desaparece al registrar historial ganadero",
    ),
    "0.10.0": (
        "Mapa en pantalla completa para el detalle, la edición de sectores y el perímetro, conservando encuadre, selección y borrador",
        "Edición de datos y contorno de sectores existentes sin volver a delimitar todo el sector y conservando su identidad y vínculos",
        "Guardado atómico de los cambios del sector y descarte seguro al cancelar sin modificar los datos guardados",
        "Borrador de sector en cian, claramente distinguible del perímetro blanco y de la selección ámbar",
        "Todos los datos existentes se conservan al actualizar, sin cambios de esquema",
    ),
    "0.7.1": (
        "Registro de lluvias más estable al cambiar la escala, sin saltos de lectura ni parpadeos",
        "Gráficos con referencias en milímetros y acumulados alineados de todos los establecimientos",
        "El alta de lluvias conserva los establecimientos filtrados y restaura los borradores existentes",
        "Menú lateral con un único icono animado, sin superposición y con cierre accesible",
        "Historial más compacto con edición y eliminación confirmada",
    ),
    "0.7.2": (
        "Navegación del menú lateral sin parpadeos ni contenido de la pantalla anterior",
        "Configuración pinta su propio fondo y nunca deja ver otra pantalla",
        "Encabezado, avisos y contenido cambian juntos al navegar y al volver con Atrás",
        "El control del menú conserva su posición y animación al cambiar de sección",
    ),
    "0.8.0": (
        "Edición de perímetros abiertos antes de cerrar: mira central, agregar puntos, mover vértices y estirar lados",
        "Contorno cartográfico sin líneas blancas sueltas al hacer zoom, con relleno, borde y vértices separados",
        "Validación visual inmediata durante el arrastre: contorno blanco si es válido y rojo si se cruza",
        "Arrastre más estable al tocar, cancelar o hacer zoom, sin sesiones pendientes",
        "Superficie estimada al cerrar y menos actualizaciones del mapa al desplazar la cámara",
        "Acciones de dibujo claras y compatibles con texto ampliado al 200 %",
    ),
    "0.9.0": (
        "Mapa integrado en el detalle, visor ampliado y selección de sectores con resumen de superficies",
        "Delimitación de sectores agrícolas, ganaderos y no productivos con mira, validación en vivo y nombres opcionales",
        "División de sectores y superficies sin clasificar por línea con ajuste al borde y vista previa",
        "Edición coordinada de fronteras compartidas conservando identidades y superficies",
        "Exclusiones interiores, reasignación explícita y administración de sectores existentes",
        "Avisos de novedad y contextuales con Más tarde y No volver a mostrar por campo",
        "Mensajes claros cuando un cambio de actividades o perímetro es incompatible con sectores",
        "Todo funciona sin conexión y conserva los datos existentes",
    ),
    "0.8.1": (
        "Mapa estable al seleccionar, arrastrar o soltar puntos: la barra inferior ya no cambia el área cartográfica",
        "Desplazamiento automático del mapa al arrastrar un punto cerca de los bordes, con el vértice bajo el dedo",
        "Las acciones del vértice seleccionado se reúnen en el menú Más y los avisos se muestran sobre el mapa",
        "El desplazamiento automático se detiene al soltar, cancelar o interrumpir el gesto y conserva el zoom",
    ),
}
INTERNAL_PATH = re.compile(
    r"^(\.github/|scripts/|docs/|gradle/|config/|gradlew|README\.md$|AGENTS\.md$|SECURITY\.md$"
    r"|build\.gradle|settings\.gradle|gradle\.properties|\.gitignore)"
)


def published_stable_tags():
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    if not repo:
        return []
    output = subprocess.check_output(
        ["gh", "api", "--paginate", f"repos/{repo}/releases?per_page=100", "--jq",
         ".[] | select(.draft == false and .prerelease == false) | .tag_name"],
        text=True,
    )
    return [
        line.strip() for line in output.splitlines()
        if re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", line.strip())
    ]


def version_key(tag):
    return tuple(int(part) for part in tag[1:].split("."))


def previous_published_tag(target):
    candidates = []
    for tag in published_stable_tags():
        if tag == target or version_key(tag) >= version_key(target):
            continue
        try:
            subprocess.check_output(["git", "rev-parse", "--verify", "--quiet", f"{tag}^{{commit}}"], stderr=subprocess.DEVNULL)
            subprocess.check_output(["git", "merge-base", "--is-ancestor", tag, "HEAD"], stderr=subprocess.DEVNULL)
        except subprocess.CalledProcessError:
            continue
        candidates.append(tag)
    return max(candidates, key=version_key) if candidates else None


def changed_files(previous):
    command = ["git", "diff", "--name-only", f"{previous}..HEAD"] if previous else ["git", "ls-files"]
    output = subprocess.check_output(command, text=True)
    return [line.strip() for line in output.splitlines() if line.strip()]


def commit_categories(previous):
    revision = f"{previous}..HEAD" if previous else "HEAD"
    output = subprocess.check_output(["git", "log", "--no-merges", "--format=%s", revision], text=True)
    phrases = {"feat": "Novedades y mejoras funcionales", "fix": "Correcciones y estabilidad", "perf": "Mejor rendimiento"}
    internal_scopes = {"build", "ci", "docs", "deps", "deploy", "release", "test", "scripts"}
    notes = []
    for subject in output.splitlines():
        match = re.match(r"^(feat|fix|perf)(?:\(([^)]+)\))?!?:", subject, re.IGNORECASE)
        if not match:
            continue
        scope = (match.group(2) or "").lower()
        if scope in internal_scopes or "build" in scope:
            continue
        phrase = phrases[match.group(1).lower()]
        if phrase not in notes:
            notes.append(phrase)
    return notes


def generated_notes():
    version = os.environ["VERSION_NAME"]
    core = field(r"^([0-9]+\.[0-9]+\.[0-9]+)(?:[-+]|$)", version)
    explicit = RELEASE_NOTES_BY_VERSION.get(core)
    if explicit:
        return "\n".join(f"- {entry}" for entry in explicit[:8])
    target = f"v{core}"
    previous = previous_published_tag(target)
    notes = []
    for path in changed_files(previous):
        if INTERNAL_PATH.match(path):
            continue
        for pattern, phrase in NOTE_MAP:
            if pattern.search(path):
                if phrase not in notes:
                    notes.append(phrase)
                break
    if not notes:
        notes = commit_categories(previous)
    if not notes:
        notes = ["Sin cambios visibles para el productor."]
    text = "\n".join(f"- {entry}" for entry in notes[:8])
    if len(text) > MAX_RELEASE_NOTES:
        text = text[:MAX_RELEASE_NOTES].rsplit("\n", 1)[0] or text[:MAX_RELEASE_NOTES]
    return text


def describe(apk, expected_cert):
    build_tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/36.0.0"
    try:
        badging = subprocess.check_output([str(build_tools / "aapt"), "dump", "badging", str(apk)], text=True)
    except subprocess.CalledProcessError as error:
        raise ValueError("Could not inspect the APK") from error
    package = field(r"^package: (.+)$", badging)
    app_id = field(r"(?:^| )name='([^']+)'", package)
    if app_id != "com.joseslavkis.agro.mobile" or "application-debuggable" in badging:
        raise ValueError("Refusing a non-production APK")
    version = field(r" versionName='([^']+)'", package)
    code = int(field(r" versionCode='([0-9]+)'", package))
    if version != os.environ["VERSION_NAME"] or code != int(os.environ["VERSION_CODE"]):
        raise ValueError("APK version does not match Gradle")
    if not 0 < code <= 2_100_000_000:
        raise ValueError("APK versionCode is outside the supported range")
    min_sdk = int(field(r"^sdkVersion:'([0-9]+)'$", badging))
    filename = asset_name()
    tag = filename.removeprefix("agro-").removesuffix(".apk")
    cert = re.sub(r"[\s:]", "", expected_cert).upper()
    verified = subprocess.check_output(
        [str(build_tools / "apksigner"), "verify", "--print-certs", str(apk)], text=True,
    )
    signers = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$", verified, re.MULTILINE)
    if (
        not re.fullmatch(r"[A-F0-9]{64}", cert)
        or [signer.upper() for signer in signers] != [cert]
        or re.search(r"^Signer #[0-9]+ certificate DN: .*Android Debug", verified, re.MULTILINE | re.IGNORECASE)
    ):
        raise ValueError("APK signing identity does not match the expected release signer")

    notes = os.environ.get("RELEASE_NOTES", "").strip()
    if not notes and os.environ.get("GITHUB_EVENT_NAME") == "push":
        notes = generated_notes()
    if not notes:
        raise ValueError("Release notes are empty")
    if len(notes) > MAX_RELEASE_NOTES or any(ord(character) < 32 and character not in "\n\t" for character in notes):
        raise ValueError("Release notes are invalid")
    repo = os.environ["GITHUB_REPOSITORY"]
    commit = os.environ["GITHUB_SHA"]
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ValueError("Expected an exact source commit")
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    return {
        "schemaVersion": 1,
        "versionName": version,
        "versionCode": code,
        "publishedAt": datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z"),
        "applicationId": app_id,
        "minSdk": min_sdk,
        "downloadUrl": f"https://github.com/{repo}/releases/download/{tag}/{filename}",
        "sizeBytes": apk.stat().st_size,
        "sha256": digest,
        "releaseNotes": notes,
        "signingCertificateSha256": cert,
        "sourceCommit": commit,
    }


def checksum(filename, metadata):
    return f"{metadata['sha256']}  {filename}\n"


def release_notes(metadata):
    repo = os.environ["GITHUB_REPOSITORY"]
    return f"{metadata['releaseNotes']}\n\nCódigo fuente: https://github.com/{repo}/commit/{metadata['sourceCommit']}\n"


def encode(directory, metadata):
    (directory / "update.json").write_text(
        json.dumps(metadata, ensure_ascii=False, indent=2) + "\n", encoding="utf-8",
    )


def prepare(directory):
    apk = directory / "app-release-signed.apk"
    filename = asset_name()
    metadata = describe(apk, (directory / "signing-cert.sha256").read_text())
    shutil.copyfile(apk, directory / filename)
    (directory / f"{filename}.sha256").write_text(checksum(filename, metadata), encoding="utf-8")
    (directory / "release-notes.md").write_text(release_notes(metadata), encoding="utf-8")
    encode(directory, metadata)


def stage(directory, staging):
    filename = asset_name()
    metadata = describe(directory / filename, os.environ.get("EXPECTED_CERT", ""))
    declared = json.loads((directory / "update.json").read_text(encoding="utf-8"))
    if not isinstance(declared, dict):
        raise ValueError("Metadata does not match the verified APK and authorized release")
    declared["publishedAt"] = metadata["publishedAt"]
    if json.dumps(declared, sort_keys=True) != json.dumps(metadata, sort_keys=True):
        raise ValueError("Metadata does not match the verified APK and authorized release")
    if (
        (directory / f"{filename}.sha256").read_text(encoding="utf-8") != checksum(filename, metadata)
        or (directory / "release-notes.md").read_text(encoding="utf-8") != release_notes(metadata)
    ):
        raise ValueError("Release files do not match the verified APK and release notes")
    encode(staging, metadata)


if __name__ == "__main__":
    try:
        if len(sys.argv) == 3:
            stage(Path(sys.argv[1]), Path(sys.argv[2]))
        else:
            prepare(Path(sys.argv[1]))
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
