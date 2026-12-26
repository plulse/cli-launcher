# The same answers in every app

CLI Launcher, CLI Desktop and CLI Keyboard work out sums, units, weights and bolt sizes by themselves, in their own code. These files hold what they must answer, and each app runs them in its tests. Change them here first, then copy them to the other two.

| File | Holds |
|---|---|
| `sums.json` | sums. The answer is `null` for one that can't be worked out. Apps may show it with `= ` in front |
| `units.json` | conversions, such as `25.4mm in` |
| `sizes.json` | the sizes found in a longer text, for apps that read text from elsewhere |
| `weights.json` | plates and steel sections: the text after `weight` |
| `threads.json` | whole `tap` and `bolt` commands |
| `sections.json` | every listed section, with its kilograms per metre |
| `bolts.json` | every metric thread, in millimetres. `fine` goes from pitch to drill |
| `inch.json` | every UNC and UNF thread. Drills are in millimetres, and spanners and holes in inches |

In each case `ask` is what was typed and `answer` is the exact text. `null` means that it is not a question of this kind, so the app goes on to its next guess or says how to use the command. Capitals and extra spaces make no difference.

## Commands

- A section works alone (`310ub40.4 6m`) and after `weight`. A plate needs `weight`, except where an app already takes it alone.
- `tap m12`, `tap m12x1.5` and `bolt m12`, and for inch threads `tap 1/2 unc`, `tap 1/2-13`, `tap 10-32`, `tap 1/2` (both threads) and `bolt 1/2`. When it can't be read, the launcher says `Use: ` and then:
  - `tap m12, tap m12x1.5, tap 1/2 unc or tap 10-32. M3 to M36, #4 to 1 1/2 in`
  - `bolt m12 or bolt 1/2. M3 to M36, 1/4 to 1 1/2 in`
  - `weight 2400x1200x6, then steel, stainless or alu, and a quantity if you like. For a section: weight 310ub40.4 6m, or 200pfc, 100x50x3 rhs, 48.3x3.2 chs, 75x75x6 ea or 100x10 flat`

## Rules

- **Rounding:** five significant figures, but never fewer than the whole number, with a half rounded up and no zeros at the end.
- **Text sizes:** a fraction such as `3/4"` is left alone. Before 1.17.0 it was read as 4 inches.
- **Length and quantity** follow the section in either order. A length needs `m` or `mm`. A quantity is `x4` or `4`, and needs a length.
- **UB and UC:** the name holds the weight. A rounded one, such as `310ub40`, finds the only section that rounds to it. One that doesn't exist gets the list of those that do.
- **Tube** (`shs`, `rhs`, `chs` or `pipe`): from its sizes, at 7850 kg/m3, rounded to three figures as in the makers' tables before the length is counted. With thickness t, the outside corners of square and rectangular tube have a radius of 2t up to 3 mm and 2.5t above. The longer side comes first in the answer, and equal sides make it SHS.
- **Angle** (`ea`, `ua` or `angle`): from the table, because many are rolled thinner than they are called. A 75x75x5 is really 4.6 mm. One that isn't in the table is worked out with square corners, to three figures, and the answer says `not a listed size`.
- **Flat:** width x thickness at 7850 kg/m3, not rounded first, so it agrees with `weight` for a plate.
- **Bolts:** the first spanner and hole are for ordinary hexagon bolts (ISO 4014 and the medium series of ISO 273). `older` is the spanner of DIN 931 where it differs. `structural` is a high-strength bolt to AS/NZS 1252, with the biggest hole AS 4100 allows: 2 mm over the bolt up to M24, and 3 mm above.
- **Tapping drills:** the thread less its pitch, rounded to a drill that is sold.
- **Inch threads:** metric is tried first, so `tap 10` is M10 and `tap #10` is the screw. A whole number needs `#`, `no`, `"`, `in`, the threads per inch or `unc` or `unf`. With one of the last three, 4, 6, 8 and 10 are the numbered screws. Threads per inch that don't belong to the size or the series are not answered.
- **Inch bolts:** ordinary hexagon bolts (ASME B18.2.1), heavy hexagon structural bolts (ASTM A325) and the normal holes of ASME B18.2.8, the same for UNC and UNF. The numbered screws have no hexagon head, so `bolt` doesn't answer for them. The hole for 9/16 is 1/16 over the bolt, like the sizes beside it. Millimetres have one decimal.
- **Inch tapping drills:** the metric drill sold for that thread. Each lies within the hole limits of class 2B in ASME B1.1, worked out from its formulas.

## Where the numbers come from

Checked on 26 December 2026 through search results that quote these pages, not in the standards themselves, which cost money. The owner has checked the steel and metric tables. The inch threads were added after that, and still need a check before a release.

- Australian Steel Institute. (n.d.). *High strength structural bolt assemblies to AS/NZS 1252* (Technical Note TN001, Version 5). It says that M20 is back to 32 mm. Bolts made to the 1996 edition have 34 mm.
- Austube Mills. (2013). *Design capacity tables for structural steel hollow sections*. The formula gives its 6.60 kg/m for 100x50x3.0 and 10.3 for 100x50x5.0.
- InfraBuild. (n.d.). *Equal angles*; *Unequal angles*; *PFC (parallel flange channels)*. https://www.infrabuild.com
- Standards Australia. (2020). *Steel structures* (AS 4100:2020), clause 14.3.2.
- SteelInfo. (n.d.). *Universal beams*; *Equal angles*; *Unequal angles*; *Parallel flange channels*; *Square hollow sections*. https://steelinfo.au
- Bayou City Bolt. (n.d.). *Heavy hex structural bolts*. https://www.bayoucitybolt.com/distributor-heavy-hex-bolts-structural-bolts.html
- Drills and Cutters. (n.d.). *Metric tap drill size chart*. https://drillsandcutters.com/metric-tap-and-drill-chart/
- Engineering ToolBox. (n.d.). *US hex bolts: Inches*. https://engineeringtoolbox.com/hex-bolts-inches-d_2051.html
- FastenerChart. (n.d.). *Clearance hole chart*. https://fastenerchart.com/clearance-hole-chart/
- NAB & SAB. (n.d.). *Hex head bolts*. https://www.nab-sab-fasteners.co.uk/nab-sab-hex-bolts
- Stahl Industry. (n.d.). *Kernlochtabelle für Gewindearten* [Tapping drill table by type of thread]. https://www.stahl-industry.de/info/kernlochtabellen.html
