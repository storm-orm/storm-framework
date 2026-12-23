// Results from the reproducible suite: one tuned PostgreSQL 17 container over TCP, JMH,
// 5 forks, 5x3s measured iterations, single thread. Values are the median fork in us/op, with
// the fork range [fastest–slowest] in brackets (see the benchmark repository's methodology). Rows are same-session comparisons; the bare SELECT 1 baseline measured ~102 us
// on this runner.
export const LIBS = {
  jdbc: {name: 'JDBC', cls: 'jdbc'},
  storm: {name: 'Storm', cls: 'storm'},
  hibernate: {name: 'Hibernate', cls: ''},
  jooq: {name: 'jOOQ', cls: ''},
  exposed: {name: 'Exposed', cls: ''},
  exposedDao: {name: 'Exposed DAO', cls: ''},
  ktorm: {name: 'Ktorm', cls: ''},
  jimmer: {name: 'Jimmer', cls: ''},
};

export const WORKLOADS = [
  {
    id: 'singleRowById',
    title: 'Primary key lookup',
    desc: 'Load one visit by primary key. The purest round-trip test: one query, one row.',
    results: {jdbc: [148.2, 147.7, 149.0], storm: [157.0, 155.3, 157.1], jimmer: [165.8, 163.8, 167.2], jooq: [175.3, 173.7, 178.4], ktorm: [181.9, 181.3, 183.1], hibernate: [182.9, 172.2, 183.9], exposed: [292.4, 289.2, 294.7], exposedDao: [307.6, 299.2, 308.3]},
    mark: ['exposed', 'exposedDao'],
    note: '† Transaction overhead.',
  },
  {
    id: 'projection',
    title: 'Projection',
    desc: 'Three columns across three tables into a flat DTO, one hundred rows.',
    results: {jdbc: [940.6, 935.4, 946.6], storm: [984.4, 981.0, 988.7], jimmer: [984.8, 975.9, 996.8], ktorm: [1001.4, 996.2, 1029.0], jooq: [1006.2, 999.6, 1009.0], hibernate: [1022.9, 1016.2, 1040.9], exposed: [1131.0, 1128.6, 1132.8], exposedDao: [1146.3, 1143.8, 1188.6]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [529.7, 528.9, 532.0], storm: [564.2, 560.6, 565.4], exposed: [566.6, 562.8, 568.0], ktorm: [583.6, 582.3, 584.9], jimmer: [588.8, 583.5, 597.6], exposedDao: [616.0, 612.6, 621.9], hibernate: [687.7, 643.7, 917.0], jooq: [694.3, 693.5, 763.7]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [454.0, 449.6, 470.3], storm: [471.8, 462.0, 497.2], exposed: [475.4, 472.2, 476.0], jimmer: [505.4, 502.9, 511.3], ktorm: [511.4, 504.2, 512.8], hibernate: [539.4, 486.9, 548.4], jooq: [615.1, 612.8, 624.4], exposedDao: [721.7, 535.7, 837.9]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [778.7, 762.3, 794.9], hibernate: [924.4, 919.6, 927.5], storm: [936.8, 930.8, 940.0], jimmer: [954.4, 953.9, 961.1], ktorm: [965.2, 938.2, 972.5], jooq: [965.3, 962.0, 986.0], exposed: [1077.4, 1075.1, 1081.6], exposedDao: [1087.4, 1083.3, 1088.7]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2239.3, 2227.2, 2292.8], ktorm: [2418.6, 2391.0, 2446.0], storm: [2450.7, 2435.4, 2479.1], jooq: [2601.7, 2558.4, 2647.6], jimmer: [3166.3, 3143.4, 3259.5], hibernate: [3185.3, 3158.8, 3197.6], exposed: [3338.5, 3305.1, 3445.5], exposedDao: [3418.3, 3326.5, 3433.9]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jooq: [845.5, 842.1, 852.1], jdbc: [1038.8, 1038.0, 1043.3], storm: [1152.7, 1146.1, 1160.6], exposed: [1325.1, 1319.0, 1330.9], hibernate: [1530.5, 1492.4, 1738.1], jimmer: [1574.4, 1563.8, 1591.4], exposedDao: [1830.7, 1820.6, 1838.4], ktorm: [1960.3, 1947.5, 2022.5]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3204.5, 3152.4, 3266.2], storm: [3276.0, 3248.2, 3280.1], jooq: [3548.1, 3504.8, 3574.5], ktorm: [3857.9, 3464.6, 4038.9], jimmer: [4524.7, 4491.0, 4582.6], hibernate: [4738.6, 4688.9, 4795.1], exposed: [4980.2, 4956.4, 5007.8], exposedDao: [5255.9, 5188.6, 5305.6]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [382.8, 381.7, 387.9], storm: [456.4, 448.4, 465.7], hibernate: [484.4, 478.8, 500.1], jooq: [501.3, 497.7, 531.0], exposed: [583.8, 575.6, 587.8], jimmer: [697.5, 692.0, 710.6], exposedDao: [814.1, 803.4, 817.5], ktorm: [1017.2, 1009.0, 1025.2]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [620.2, 617.0, 636.8], jimmer: [638.8, 635.1, 653.9], storm: [659.5, 652.0, 670.7], hibernate: [687.7, 672.0, 698.4], jooq: [708.1, 706.3, 716.4], exposedDao: [758.8, 754.1, 761.3], ktorm: [791.3, 783.7, 793.7], exposed: [821.3, 813.4, 824.2]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [724.5, 720.0, 732.3], storm: [837.7, 831.4, 838.7], jimmer: [962.9, 948.6, 969.5], jooq: [987.1, 973.8, 1141.0], exposed: [1002.4, 999.7, 1006.6], hibernate: [1011.1, 1008.8, 1014.7], ktorm: [1204.1, 1195.6, 1210.0], exposedDao: [1834.9, 1823.6, 1866.8]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2289.2, 2274.8, 2295.8], storm: [3017.8, 3007.6, 3079.2], exposed: [3670.5, 3626.3, 3691.4], jooq: [4390.5, 4308.6, 4405.9], hibernate: [4691.0, 4661.9, 4715.5], jimmer: [5363.6, 5295.7, 5448.4], exposedDao: [6355.2, 6272.5, 6450.5], ktorm: [6729.6, 6594.7, 6747.5]},
  },
];
