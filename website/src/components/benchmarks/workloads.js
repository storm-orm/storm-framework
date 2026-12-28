// Results from the reproducible suite: one tuned PostgreSQL 17 container over TCP, JMH,
// 5 forks, 5x3s measured iterations, single thread. Values are the median fork in us/op, with
// the fork range [fastest–slowest] in brackets (see the benchmark repository's methodology). Rows are same-session comparisons; the bare SELECT 1 baseline measured ~120 us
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
    results: {jdbc: [173.3, 171.4, 174.2], storm: [177.7, 176.7, 178.9], jimmer: [186.3, 185.1, 188.6], hibernate: [187.8, 186.9, 190.0], jooq: [198.3, 196.3, 198.9], ktorm: [204.4, 202.0, 205.8], exposed: [340.6, 338.6, 342.2], exposedDao: [358.8, 357.6, 362.6]},
    mark: ['exposed', 'exposedDao'],
    note: '† Transaction overhead.',
  },
  {
    id: 'selectedColumns',
    title: 'Selected columns',
    desc: 'Three columns across three tables into a flat row type, one hundred rows.',
    results: {jdbc: [961.6, 943.0, 969.3], jimmer: [978.9, 974.3, 998.8], hibernate: [980.8, 976.3, 1000.3], storm: [985.2, 983.2, 1003.1], ktorm: [997.6, 994.2, 1002.4], jooq: [1005.0, 1000.2, 1013.9], exposed: [1174.6, 1165.0, 1183.4], exposedDao: [1183.0, 1174.5, 1187.9]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [594.5, 591.0, 596.9], hibernate: [618.5, 614.5, 623.3], storm: [622.3, 619.9, 630.9], exposed: [628.8, 626.4, 632.5], ktorm: [641.6, 638.3, 643.8], jimmer: [648.5, 642.3, 655.7], exposedDao: [674.5, 671.2, 680.1], jooq: [771.9, 768.6, 783.1]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [513.0, 511.7, 514.7], storm: [534.9, 533.9, 541.3], exposed: [538.2, 535.9, 543.7], jimmer: [548.1, 547.8, 550.4], hibernate: [552.4, 549.3, 557.6], ktorm: [558.0, 556.5, 561.3], exposedDao: [566.9, 565.4, 576.1], jooq: [700.4, 695.1, 705.9]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [750.1, 746.0, 755.0], jimmer: [934.0, 931.1, 940.9], hibernate: [934.6, 928.6, 936.1], jooq: [951.4, 950.1, 957.9], storm: [952.0, 949.5, 954.9], ktorm: [952.9, 946.4, 962.6], exposed: [1112.1, 1104.0, 1118.7], exposedDao: [1123.3, 1121.2, 1129.2]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2438.6, 2427.1, 2469.4], ktorm: [2653.7, 2645.5, 2664.0], storm: [2679.0, 2636.3, 2717.0], exposed: [2762.3, 2749.6, 2768.1], exposedDao: [2793.8, 2774.2, 2868.2], jooq: [2848.8, 2838.4, 2856.8], hibernate: [3870.3, 3862.4, 3892.4], jimmer: [3883.0, 3801.4, 3944.2]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jooq: [883.9, 877.9, 888.9], jdbc: [1055.5, 1046.0, 1066.9], storm: [1148.5, 1140.5, 1149.3], hibernate: [1340.3, 1334.2, 1348.1], exposed: [1364.2, 1355.4, 1378.5], jimmer: [1534.4, 1528.4, 1558.0], exposedDao: [1854.9, 1845.1, 1857.3], ktorm: [1921.8, 1875.2, 1938.6]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3382.7, 3363.5, 3424.2], storm: [3628.9, 3579.0, 3647.0], ktorm: [3658.3, 3637.1, 3674.3], exposed: [3782.5, 3765.9, 3832.6], jooq: [3824.3, 3768.5, 3835.4], hibernate: [5977.2, 5882.6, 6038.5], jimmer: [6046.9, 5992.1, 6081.4], exposedDao: [6650.4, 6628.6, 6654.7]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [383.7, 382.4, 384.1], storm: [449.1, 446.4, 453.5], hibernate: [480.7, 479.4, 481.4], jooq: [492.0, 490.8, 499.8], exposed: [604.0, 601.2, 607.2], jimmer: [861.0, 857.2, 867.4], exposedDao: [907.2, 898.6, 909.3], ktorm: [1013.6, 1011.7, 1020.5]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [641.0, 625.4, 643.6], storm: [666.4, 660.1, 674.8], jimmer: [687.8, 682.9, 690.8], hibernate: [692.8, 689.7, 701.4], jooq: [708.1, 706.1, 721.6], ktorm: [791.8, 789.5, 800.9], exposedDao: [849.3, 840.0, 861.1], exposed: [854.4, 853.4, 855.2]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [726.1, 719.4, 736.8], storm: [815.0, 809.5, 817.0], jimmer: [834.7, 826.5, 837.2], jooq: [989.1, 984.7, 991.6], hibernate: [1026.1, 1018.8, 1036.8], exposed: [1033.4, 1025.1, 1049.3], ktorm: [1231.6, 1217.8, 1236.7], exposedDao: [1860.2, 1847.8, 1902.4]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2412.8, 2388.0, 2422.9], storm: [2878.2, 2833.3, 2929.6], jimmer: [2892.5, 2876.0, 2922.1], exposed: [3716.4, 3705.3, 3760.4], jooq: [4526.7, 4518.8, 4666.7], hibernate: [4984.1, 4889.7, 5220.7], exposedDao: [6502.9, 6377.7, 6604.8], ktorm: [6748.7, 6578.3, 6859.2]},
  },
];
