$base = ''d:\Coding\gruppo-08-will-of-the-void-backend\api\src\main''
$tb = [char]9
$nl = [environment]::NewLine
$dq = [char]34

function Rep($p, $old, $new, $label) {
    $c = [System.IO.File]::ReadAllText($p)
    if (-not $c.Contains($old)) { Write-Host ''FAIL: $label''; return $false }
    [System.IO.File]::WriteAllText($p, $c.Replace($old, $new))
    Write-Host ''OK: $label''
    return $true
}

# BattleRepository.java
$p = ''$base\java\com\horizonglitch\wotv\battle\BattleRepository.java''
$old = ''and (b.challenger.id = :playerId or b.opponent.id = :playerId)'' + $dq + '')''
$s1 = $dq + ''select count(b) from Battle b where b.status = com.horizonglitch.wotv.battle.BattleStatus.PENDING '' + $dq
$s2 = $dq + ''and b.opponent.id = :playerId'' + $dq
$new = $old + $nl + $nl + $tb + ''/** Counts PENDING challenges received by the player (they are the opponent). */'' + $nl + $tb + ''@Query('' + $s1 + $nl + $tb + $tb + ''+ '' + $s2 + '')'' + $nl + $tb + ''long countPendingReceived(@Param('' + $dq + ''playerId'' + $dq + '') Long playerId);''
Rep $p $old $new ''BattleRepository.java''

# CatalogResponses.java
$p = ''$base\java\com\horizonglitch\wotv\card\CatalogResponses.java''
$c = [System.IO.File]::ReadAllText($p)
$old1 = ''deckRules) {''
$new1 = $tb + ''DeckRulesView deckRules, EconomyView economy) {''
$c = $c.Replace($old1, $new1)
$old2 = ''public record DeckRulesView(int deckSize, int maxPerElementalFaction, int maxSavedDecks) {'' + $nl + $tb + ''}''
$new2 = $old2 + $nl + $nl + $tb + ''/** Shard bonus amounts and configurable conditions, already computed from app.economy.*. */'' + $nl + $tb + ''public record EconomyView('' + $nl + $tb + $tb + ''int daily,'' + $nl + $tb + $tb + ''int registration,'' + $nl + $tb + $tb + ''int comeback,'' + $nl + $tb + $tb + ''int email,'' + $nl + $tb + $tb + ''int invite,'' + $nl + $tb + $tb + ''int orbit,'' + $nl + $tb + $tb + ''int seasonOrbit1,'' + $nl + $tb + $tb + ''int seasonOrbit2,'' + $nl + $tb + $tb + ''int seasonOrbit3,'' + $nl + $tb + $tb + ''int seasonOrbit4,'' + $nl + $tb + $tb + ''int comebackAbsenceDays,'' + $nl + $tb + $tb + ''int comebackIntervalDays,'' + $nl + $tb + $tb + ''int inviteRequiredOpponents) {'' + $nl + $tb + ''}''
if (-not $c.Contains($old1)) { Write-Host ''FAIL: CatalogResponses GameData'' }
elseif (-not $c.Contains($old2)) { Write-Host ''FAIL: CatalogResponses DeckRulesView'' }
else { [System.IO.File]::WriteAllText($p, $c.Replace($old2, $new2)); Write-Host ''OK: CatalogResponses'' }
