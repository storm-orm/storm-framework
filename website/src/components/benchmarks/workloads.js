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
    results: {jdbc: [175.1, 174.9, 176.5], storm: [181.5, 181.0, 183.4], jimmer: [196.0, 190.9, 198.8], hibernate: [197.1, 193.1, 198.3], jooq: [206.4, 205.4, 207.0], ktorm: [210.6, 208.8, 211.3], exposed: [355.1, 353.9, 358.1], exposedDao: [369.3, 367.2, 375.5]},
    mark: ['exposed', 'exposedDao'],
    note: '† Every read runs in a transaction, with a BEGIN and a COMMIT.',
  },
  {
    id: 'selectedColumns',
    title: 'Selected columns',
    desc: 'Three columns across three tables into a flat row type, one hundred rows.',
    results: {jdbc: [951.6, 948.6, 957.1], hibernate: [968.6, 966.4, 977.0], storm: [971.2, 969.3, 988.0], jimmer: [984.2, 979.9, 1003.1], jooq: [1005.7, 1002.8, 1011.6], ktorm: [1008.1, 1004.9, 1011.2], exposedDao: [1197.8, 1195.8, 1216.2], exposed: [1198.8, 1192.2, 1207.3]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [745.9, 741.7, 760.6], storm: [763.7, 761.9, 768.9], hibernate: [768.0, 760.1, 768.9], ktorm: [783.1, 780.0, 794.2], jimmer: [787.9, 778.1, 791.5], jooq: [799.6, 790.9, 809.9], exposed: [948.1, 945.3, 948.9], exposedDao: [995.8, 981.7, 1000.6]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [617.1, 613.5, 618.9], storm: [639.0, 633.0, 646.5], hibernate: [642.1, 640.5, 648.8], exposed: [659.0, 650.0, 670.0], ktorm: [665.7, 659.8, 672.9], jimmer: [666.4, 664.3, 671.1], exposedDao: [698.5, 695.5, 706.5], jooq: [800.2, 798.7, 814.8]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [526.1, 524.1, 534.7], storm: [545.9, 545.7, 553.2], exposed: [555.8, 553.5, 564.4], hibernate: [562.1, 557.5, 568.1], jimmer: [568.1, 560.4, 570.6], ktorm: [581.8, 579.0, 591.1], exposedDao: [586.7, 579.5, 595.4], jooq: [717.3, 716.9, 718.3]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2499.2, 2470.6, 2533.5], storm: [2705.9, 2691.8, 2731.5], exposed: [2794.8, 2780.3, 2818.3], ktorm: [2837.5, 2774.7, 2919.2], exposedDao: [2970.6, 2922.1, 3002.7], jooq: [2972.0, 2957.5, 2999.4], jimmer: [3992.7, 3940.7, 4007.6], hibernate: [3995.6, 3962.8, 4036.4]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3482.3, 3438.1, 3493.6], storm: [3629.9, 3595.9, 3646.8], ktorm: [3788.5, 3732.2, 3861.9], exposed: [3876.5, 3861.6, 3885.1], jooq: [3946.7, 3922.7, 3966.5], jimmer: [6193.3, 6157.2, 6242.8], hibernate: [6240.6, 6228.2, 6273.2], exposedDao: [7226.0, 7156.1, 7256.9]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [387.0, 385.3, 392.6], storm: [440.1, 437.4, 441.2], hibernate: [487.0, 484.9, 490.5], jooq: [495.1, 493.2, 498.9], exposed: [623.1, 619.2, 630.6], jimmer: [888.8, 879.2, 899.4], exposedDao: [951.7, 934.7, 960.4], ktorm: [1031.5, 1024.6, 1055.9]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [643.3, 637.6, 647.7], jimmer: [670.1, 666.1, 672.3], storm: [673.2, 671.0, 675.3], hibernate: [696.8, 694.0, 699.8], jooq: [741.0, 737.9, 754.1], ktorm: [813.6, 807.7, 832.9], exposedDao: [844.6, 836.8, 846.4], exposed: [876.0, 865.3, 891.8]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [738.0, 726.9, 753.0], storm: [807.0, 795.7, 813.9], jimmer: [825.2, 815.2, 825.9], jooq: [990.1, 982.3, 1003.9], hibernate: [1027.5, 1020.6, 1047.2], exposed: [1047.9, 1045.2, 1069.5], ktorm: [1249.2, 1226.3, 1257.8], exposedDao: [1500.1, 1481.0, 1508.2]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2435.0, 2426.4, 2479.7], storm: [2832.7, 2790.7, 2857.3], jimmer: [2975.2, 2969.0, 3053.1], exposed: [3744.1, 3695.4, 3846.1], jooq: [4534.5, 4487.4, 4572.2], hibernate: [5007.3, 4990.0, 5075.0], exposedDao: [6012.9, 5973.3, 6075.3], ktorm: [7021.6, 6829.7, 7091.3]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jdbc: [618.5, 607.7, 625.3], storm: [706.3, 702.0, 708.5], jimmer: [801.2, 791.8, 815.7], jooq: [880.7, 874.6, 890.9], hibernate: [1319.5, 1316.5, 1332.8], exposedDao: [1325.9, 1304.7, 1332.6], exposed: [1392.2, 1390.8, 1406.2], ktorm: [1931.9, 1928.0, 1961.8]},
  },
  {
    id: 'manyToMany',
    title: 'Many-to-many',
    desc: 'Load the vets of a city, each with their list of specialties, through a coupling table.',
    results: {jdbc: [436.7, 423.1, 443.9], storm: [466.3, 464.6, 475.3], hibernate: [544.0, 541.7, 549.6], jimmer: [702.1, 694.1, 709.6], exposed: [705.5, 704.0, 725.2], ktorm: [761.5, 759.1, 773.1], exposedDao: [947.3, 941.6, 954.4], jooq: [1454.6, 1447.7, 1463.7]},
  },
];
