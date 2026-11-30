/**
 * Antybot, ograniczenia dostępu i bramka fail-closed SQL/Discord.
 *
 * <p>Spis klas i odpowiedzialności:
 * <ul>
 * <li>{@code AntiBotGuard} — Pomocniczy element logiki tego pakietu.</li>
 * <li>{@code CommandVisibilityPolicy} — Waliduje reguły dostępu i zachowania.</li>
 * <li>{@code ConnectionAdmissionGate} — Odmawia logowania, dopóki SQL i Discord oraz dane modułów nie są gotowe.</li>
 * <li>{@code CoreFeatureDefaults} — Niezmienna konfiguracja antybota i premium skórek bez Security.json.</li>
 * <li>{@code RegionActorPolicy} — Waliduje reguły dostępu i zachowania.</li>
 * <li>{@code CoreAccess} — Kontroluje dostęp do zgodnych wstecznie węzłów uprawnień core.*.</li>
 * </ul>
 */
package pl.lokos.core.security;
