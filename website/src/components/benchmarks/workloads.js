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
    results: {jdbc: [171.1, 169.9, 171.4], storm: [174.5, 173.5, 176.6], jimmer: [183.2, 181.5, 186.5], hibernate: [187.1, 186.4, 188.5], jooq: [197.2, 196.2, 197.8], ktorm: [202.5, 200.0, 203.5], exposed: [337.5, 336.9, 341.3], exposedDao: [350.5, 349.3, 358.4]},
    mark: ['exposed', 'exposedDao'],
    note: '† Every read runs in a transaction, with a BEGIN and a COMMIT.',
  },
  {
    id: 'selectedColumns',
    title: 'Selected columns',
    desc: 'Three columns across three tables into a flat row type, one hundred rows.',
    results: {jdbc: [951.5, 949.2, 954.9], hibernate: [963.7, 961.4, 975.5], storm: [968.1, 965.2, 971.9], jimmer: [985.7, 969.2, 990.1], ktorm: [1009.7, 982.8, 1020.9], jooq: [1011.6, 991.8, 1012.1], exposedDao: [1155.9, 1153.9, 1162.6], exposed: [1156.4, 1146.3, 1160.9]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [739.3, 736.8, 750.6], hibernate: [753.1, 748.5, 753.3], storm: [757.6, 757.5, 759.8], ktorm: [770.4, 766.7, 786.9], jimmer: [773.9, 763.1, 780.7], jooq: [779.3, 768.0, 784.9], exposed: [935.0, 933.7, 940.4], exposedDao: [960.2, 947.7, 966.8]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [587.3, 585.8, 592.7], hibernate: [612.8, 609.6, 614.3], storm: [615.6, 612.5, 619.2], exposed: [621.7, 619.4, 626.3], ktorm: [632.0, 631.1, 639.0], jimmer: [638.5, 636.3, 645.6], exposedDao: [666.0, 662.4, 671.3], jooq: [767.5, 765.4, 773.9]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [509.8, 508.9, 514.9], storm: [523.8, 522.0, 529.3], exposed: [537.9, 533.9, 541.1], hibernate: [540.4, 540.1, 546.2], jimmer: [543.2, 543.0, 544.7], ktorm: [552.6, 549.9, 558.3], exposedDao: [555.1, 553.2, 559.1], jooq: [693.1, 692.1, 697.3]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2405.6, 2393.1, 2453.9], storm: [2630.3, 2611.1, 2635.8], ktorm: [2631.2, 2619.0, 2696.7], exposed: [2715.8, 2713.0, 2742.4], exposedDao: [2764.6, 2750.2, 2829.7], jooq: [2802.9, 2794.5, 2846.4], hibernate: [3813.2, 3794.5, 3818.3], jimmer: [3848.4, 3831.4, 3917.7]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3342.4, 3325.0, 3356.9], storm: [3497.9, 3452.0, 3556.8], ktorm: [3534.8, 3529.4, 3563.8], exposed: [3693.5, 3687.2, 3703.7], jooq: [3711.3, 3690.2, 3731.6], hibernate: [6010.8, 5984.1, 6042.4], jimmer: [6060.3, 6010.0, 6072.6], exposedDao: [6818.2, 6774.6, 7003.1]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [380.0, 375.5, 386.8], storm: [432.8, 427.2, 436.2], jooq: [434.5, 433.2, 435.0], hibernate: [473.2, 471.6, 475.4], exposed: [600.9, 598.8, 615.8], jimmer: [864.8, 862.7, 871.3], exposedDao: [891.2, 884.5, 893.4], ktorm: [1007.0, 1002.0, 1009.5]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [622.1, 619.8, 642.1], jimmer: [653.3, 649.7, 659.1], storm: [660.6, 646.8, 667.4], hibernate: [676.2, 673.9, 684.0], jooq: [676.7, 672.7, 684.5], ktorm: [788.2, 782.5, 796.3], exposedDao: [804.8, 802.0, 811.5], exposed: [854.8, 850.5, 860.7]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [720.4, 713.9, 728.6], storm: [793.3, 787.1, 810.2], jimmer: [803.3, 795.8, 808.4], jooq: [808.4, 807.9, 814.2], hibernate: [1016.0, 1013.2, 1070.8], exposed: [1043.5, 1034.8, 1067.4], ktorm: [1209.2, 1186.4, 1240.4], exposedDao: [1433.7, 1420.9, 1445.1]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2391.0, 2387.4, 2404.7], storm: [2776.7, 2767.5, 2798.7], jimmer: [2894.4, 2875.6, 2935.2], jooq: [3004.4, 2988.9, 3028.7], exposed: [3704.7, 3673.9, 3808.0], hibernate: [4964.7, 4896.5, 5013.0], exposedDao: [5901.6, 5729.6, 6019.6], ktorm: [6776.2, 6733.2, 6992.8]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jdbc: [601.7, 597.9, 607.6], storm: [681.9, 676.9, 685.5], jimmer: [765.2, 762.1, 770.9], jooq: [858.0, 852.4, 864.1], exposed: [1003.2, 996.8, 1022.6], ktorm: [1203.5, 1195.1, 1218.1], exposedDao: [1259.6, 1252.5, 1273.5], hibernate: [1311.9, 1291.5, 1319.5]},
  },
  {
    id: 'manyToMany',
    title: 'Many-to-many',
    desc: 'Load the vets of a city, each with their list of specialties, through a coupling table.',
    results: {jdbc: [420.5, 417.2, 427.1], storm: [457.5, 454.5, 461.3], jooq: [483.5, 477.4, 485.4], hibernate: [528.5, 526.1, 530.8], ktorm: [631.6, 627.3, 641.0], jimmer: [676.1, 670.5, 683.0], exposed: [702.0, 683.9, 705.0], exposedDao: [899.8, 896.8, 914.9]},
  },
];
