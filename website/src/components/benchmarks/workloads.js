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
    results: {jdbc: [170.8, 169.4, 171.8], storm: [177.2, 176.4, 178.9], jimmer: [184.4, 184.2, 187.2], hibernate: [190.3, 189.5, 191.8], jooq: [197.9, 196.8, 199.3], ktorm: [203.7, 203.1, 204.2], exposed: [338.5, 337.5, 342.4], exposedDao: [354.0, 353.1, 356.8]},
    mark: ['exposed', 'exposedDao'],
    note: '† Every read runs in a transaction, with a BEGIN and a COMMIT.',
  },
  {
    id: 'selectedColumns',
    title: 'Selected columns',
    desc: 'Three columns across three tables into a flat row type, one hundred rows.',
    results: {jdbc: [950.4, 943.9, 957.3], storm: [964.3, 961.6, 967.7], hibernate: [965.1, 963.7, 967.9], jimmer: [971.4, 970.3, 981.2], jooq: [992.2, 986.8, 995.2], ktorm: [995.8, 986.6, 1000.9], exposed: [1149.6, 1145.3, 1158.5], exposedDao: [1172.8, 1168.2, 1179.8]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [737.6, 734.3, 744.3], hibernate: [754.3, 753.6, 755.6], storm: [757.2, 756.7, 766.3], jimmer: [768.1, 767.7, 772.0], ktorm: [771.1, 766.4, 772.0], jooq: [775.4, 770.4, 780.9], exposed: [936.5, 933.5, 944.5], exposedDao: [953.3, 950.4, 957.3]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [587.6, 587.0, 592.0], storm: [616.3, 615.1, 619.4], exposed: [625.0, 621.6, 627.9], hibernate: [625.7, 622.6, 632.6], ktorm: [637.9, 636.4, 639.8], jimmer: [644.7, 642.8, 645.9], exposedDao: [672.9, 670.2, 678.9], jooq: [774.2, 771.6, 778.1]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [510.5, 509.8, 513.0], storm: [530.9, 530.0, 534.0], exposed: [535.1, 533.9, 541.3], jimmer: [548.1, 546.7, 553.7], hibernate: [549.5, 548.4, 554.6], ktorm: [559.0, 557.2, 561.3], exposedDao: [564.3, 561.2, 566.5], jooq: [704.6, 693.3, 714.5]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2419.4, 2392.0, 2425.5], storm: [2628.1, 2608.9, 2664.9], ktorm: [2670.3, 2654.0, 2734.2], exposed: [2718.8, 2691.8, 2725.3], exposedDao: [2774.9, 2742.8, 2809.2], jooq: [2837.4, 2829.3, 2867.0], jimmer: [3847.9, 3844.3, 3862.3], hibernate: [3863.1, 3834.4, 3898.4]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3307.2, 3300.9, 3384.3], storm: [3446.2, 3430.5, 3468.2], ktorm: [3570.9, 3508.8, 3660.4], exposed: [3708.4, 3685.1, 3743.2], jooq: [3715.8, 3671.2, 3775.3], jimmer: [6050.8, 6031.3, 6164.5], hibernate: [6124.5, 6064.2, 6139.7], exposedDao: [6851.4, 6779.1, 6924.3]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [378.1, 376.7, 380.5], storm: [432.9, 428.0, 433.6], jooq: [434.4, 433.5, 436.8], hibernate: [473.3, 470.7, 478.5], exposed: [606.3, 600.1, 620.3], jimmer: [860.5, 857.4, 867.1], exposedDao: [896.0, 892.0, 907.1], ktorm: [1010.6, 1003.7, 1019.0]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [631.4, 618.1, 633.4], jimmer: [652.7, 651.8, 655.9], storm: [658.5, 650.8, 664.6], hibernate: [676.8, 675.0, 680.4], jooq: [680.9, 674.2, 692.9], ktorm: [788.0, 783.6, 802.0], exposedDao: [798.6, 794.5, 815.5], exposed: [849.4, 844.5, 862.2]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [723.7, 717.9, 734.9], storm: [790.9, 785.2, 808.1], jimmer: [804.1, 801.3, 807.2], jooq: [821.5, 816.0, 826.5], hibernate: [1017.2, 1010.0, 1020.1], exposed: [1044.4, 1028.7, 1048.4], ktorm: [1221.6, 1202.6, 1236.3], exposedDao: [1443.0, 1431.5, 1450.2]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2381.9, 2368.3, 2431.4], storm: [2799.9, 2762.5, 2817.9], jimmer: [2931.9, 2918.6, 2957.1], jooq: [3016.6, 3013.3, 3034.2], exposed: [3678.1, 3639.9, 3795.3], hibernate: [4884.1, 4857.6, 4936.8], exposedDao: [5788.0, 5740.4, 6010.7], ktorm: [6755.3, 6655.6, 6869.9]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jdbc: [602.0, 595.3, 603.3], storm: [686.7, 676.9, 688.5], jimmer: [782.5, 770.6, 796.3], jooq: [858.0, 852.1, 863.0], exposed: [1013.6, 994.2, 1015.2], ktorm: [1215.0, 1210.5, 1234.9], exposedDao: [1268.6, 1262.5, 1274.6], hibernate: [1315.7, 1312.8, 1327.9]},
  },
  {
    id: 'manyToMany',
    title: 'Many-to-many',
    desc: 'Load the vets of a city, each with their list of specialties, through a coupling table.',
    results: {jdbc: [420.4, 415.7, 425.6], storm: [458.9, 454.8, 461.5], jooq: [485.4, 484.2, 487.2], hibernate: [535.7, 530.2, 537.7], ktorm: [637.9, 632.4, 640.2], jimmer: [679.1, 668.0, 684.9], exposed: [685.7, 682.1, 691.4], exposedDao: [908.0, 903.7, 916.6]},
  },
];
